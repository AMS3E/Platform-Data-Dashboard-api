package com.dashboard.platform.authentication.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authentication.dto.request.ChangePasswordRequest;
import com.dashboard.platform.authentication.dto.request.LoginRequest;
import com.dashboard.platform.authentication.dto.request.RegisterRequest;
import com.dashboard.platform.authentication.dto.response.AuthResponse;
import com.dashboard.platform.authentication.dto.response.CurrentUserResponse;
import com.dashboard.platform.authentication.entity.RefreshTokenRevocationReason;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.mapper.UserMapper;
import com.dashboard.platform.authentication.repository.UserRepository;
import com.dashboard.platform.authentication.service.AuthService;
import com.dashboard.platform.authentication.service.AuthSession;
import com.dashboard.platform.authentication.service.IssuedRefreshToken;
import com.dashboard.platform.authentication.service.RefreshTokenService;
import com.dashboard.platform.authentication.service.RotationResult;
import com.dashboard.platform.authorization.service.RoleService;
import com.dashboard.platform.common.exception.AccountLockedException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.FieldValidationException;
import com.dashboard.platform.common.exception.ForbiddenException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.exception.UnauthorizedException;
import com.dashboard.platform.common.util.ClientInfo;
import com.dashboard.platform.config.AuthProperties;
import com.dashboard.platform.security.service.IssuedAccessToken;
import com.dashboard.platform.security.service.JwtTokenService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid email or password.";

    private final UserRepository userRepository;
    private final RoleService roleService;
    private final RefreshTokenService refreshTokenService;
    private final JwtTokenService jwtTokenService;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;
    private final AuditLogService auditLogService;
    private final AuthProperties authProperties;
    private final Clock clock;

    /** Hash used to keep sign-in timing constant when the email is unknown. */
    private volatile String dummyPasswordHash;

    @Override
    @Transactional
    public CurrentUserResponse register(RegisterRequest request) {
        if (!authProperties.registrationEnabled()) {
            throw new ForbiddenException("registration-disabled", "Self-registration is disabled.");
        }
        User user = userMapper.toEntity(request);
        rejectPasswordContainingEmail(request.password(), user.getEmail(), "password");
        if (userRepository.existsByEmail(user.getEmail())) {
            throw new ConflictException("email-already-registered", "An account with this email already exists.");
        }
        user.changePassword(passwordEncoder.encode(request.password()), clock.instant());
        user.replaceRoles(Set.of(roleService.defaultRole()));
        User saved = userRepository.save(user);
        auditLogService.record(AuditEventRequest.byUser(saved.getId(), AuditActions.USER_REGISTERED, "USER",
                saved.getId(), AuditOutcome.SUCCESS, Map.of()));
        return userMapper.toCurrentUserResponse(saved);
    }

    @Override
    @Transactional(noRollbackFor = {UnauthorizedException.class, AccountLockedException.class})
    public AuthSession login(LoginRequest request, ClientInfo client) {
        String email = userMapper.normalizeEmail(request.email());
        Instant now = clock.instant();
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            passwordEncoder.matches(request.password(), dummyHash());
            auditLogService.record(AuditEventRequest.bySystem(AuditActions.LOGIN_FAILED, "USER", null,
                    AuditOutcome.FAILURE, Map.of("reason", "unknown-email")));
            throw invalidCredentials();
        }
        if (user.isLockedAt(now)) {
            auditLogService.record(AuditEventRequest.byUser(user.getId(), AuditActions.LOGIN_FAILED, "USER",
                    user.getId(), AuditOutcome.DENIED, Map.of("reason", "locked")));
            throw new AccountLockedException(Duration.between(now, user.getLockedUntil()));
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            boolean locked = user.registerFailedLogin(authProperties.maxFailedAttempts(),
                    authProperties.lockoutDuration(), now);
            userRepository.save(user);
            auditLogService.record(AuditEventRequest.byUser(user.getId(),
                    locked ? AuditActions.ACCOUNT_LOCKED : AuditActions.LOGIN_FAILED, "USER", user.getId(),
                    AuditOutcome.FAILURE, Map.of("reason", "bad-password")));
            if (locked) {
                throw new AccountLockedException(authProperties.lockoutDuration());
            }
            throw invalidCredentials();
        }
        if (!user.isActive()) {
            auditLogService.record(AuditEventRequest.byUser(user.getId(), AuditActions.LOGIN_FAILED, "USER",
                    user.getId(), AuditOutcome.DENIED, Map.of("reason", "disabled")));
            throw invalidCredentials();
        }
        user.registerSuccessfulLogin(now);
        userRepository.save(user);
        IssuedRefreshToken refreshToken = refreshTokenService.issue(user, null, request.persistentSession(), client);
        auditLogService.record(AuditEventRequest.byUser(user.getId(), AuditActions.LOGIN_SUCCEEDED, "USER",
                user.getId(), AuditOutcome.SUCCESS, Map.of()));
        return new AuthSession(buildResponse(user), refreshToken);
    }

    @Override
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public AuthSession refresh(String rawRefreshToken, ClientInfo client) {
        RotationResult result = refreshTokenService.rotate(rawRefreshToken, client);
        User user = userRepository.findWithRolesById(result.user().getId()).orElseThrow(this::invalidSession);
        return new AuthSession(buildResponse(user), result.next());
    }

    @Override
    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokenService.revokeFamily(rawRefreshToken, RefreshTokenRevocationReason.LOGOUT);
    }

    @Override
    @Transactional(readOnly = true)
    public CurrentUserResponse currentUser(UUID userId) {
        return userRepository.findWithRolesById(userId).map(userMapper::toCurrentUserResponse)
                .orElseThrow(() -> new NotFoundException("User not found."));
    }

    @Override
    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request, String currentRawRefreshToken) {
        User user = userRepository.findWithRolesById(userId).orElseThrow(() -> new NotFoundException("User not found."));
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new FieldValidationException("currentPassword", "is incorrect");
        }
        rejectPasswordContainingEmail(request.newPassword(), user.getEmail(), "newPassword");
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new FieldValidationException("newPassword", "must differ from the current password");
        }
        user.changePassword(passwordEncoder.encode(request.newPassword()), clock.instant());
        userRepository.save(user);
        UUID keepFamily = refreshTokenService.familyOf(currentRawRefreshToken).orElse(null);
        refreshTokenService.revokeAllForUser(userId, keepFamily, RefreshTokenRevocationReason.PASSWORD_CHANGED);
        auditLogService.record(AuditEventRequest.byUser(userId, AuditActions.PASSWORD_CHANGED, "USER", userId,
                AuditOutcome.SUCCESS, Map.of()));
    }

    private AuthResponse buildResponse(User user) {
        IssuedAccessToken accessToken = jwtTokenService.issueAccessToken(userMapper.toAuthenticatedUser(user));
        return new AuthResponse(accessToken.value(), "Bearer", accessToken.expiresAt(),
                userMapper.toCurrentUserResponse(user));
    }

    private void rejectPasswordContainingEmail(String password, String email, String field) {
        String localPart = email.contains("@") ? email.substring(0, email.indexOf('@')) : email;
        if (localPart.length() >= 3 && password.toLowerCase(Locale.ROOT).contains(localPart.toLowerCase(Locale.ROOT))) {
            throw new FieldValidationException(field, "must not contain your email address");
        }
    }

    private String dummyHash() {
        String hash = dummyPasswordHash;
        if (hash == null) {
            hash = passwordEncoder.encode("timing-equalisation-placeholder");
            dummyPasswordHash = hash;
        }
        return hash;
    }

    private UnauthorizedException invalidCredentials() {
        return new UnauthorizedException("invalid-credentials", INVALID_CREDENTIALS_MESSAGE);
    }

    private UnauthorizedException invalidSession() {
        return new UnauthorizedException("invalid-refresh-token", "Your session has expired. Please sign in again.");
    }
}
