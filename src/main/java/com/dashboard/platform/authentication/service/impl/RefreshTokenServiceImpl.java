package com.dashboard.platform.authentication.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authentication.entity.RefreshToken;
import com.dashboard.platform.authentication.entity.RefreshTokenRevocationReason;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.repository.RefreshTokenRepository;
import com.dashboard.platform.authentication.service.IssuedRefreshToken;
import com.dashboard.platform.authentication.service.RefreshTokenService;
import com.dashboard.platform.authentication.service.RotationResult;
import com.dashboard.platform.common.exception.UnauthorizedException;
import com.dashboard.platform.common.util.ClientInfo;
import com.dashboard.platform.common.util.Hashing;
import com.dashboard.platform.common.util.SecureTokens;
import com.dashboard.platform.common.util.UuidV7;
import com.dashboard.platform.security.JwtProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenServiceImpl implements RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtProperties jwtProperties;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Override
    @Transactional
    public IssuedRefreshToken issue(User user, UUID familyId, boolean persistent, ClientInfo client) {
        String raw = SecureTokens.randomUrlSafe(TOKEN_BYTES);
        Instant now = clock.instant();
        RefreshToken token = refreshTokenRepository.save(RefreshToken.builder()
                .user(user)
                .familyId(familyId != null ? familyId : UuidV7.generate())
                .tokenHash(Hashing.sha256Hex(raw))
                .persistent(persistent)
                .createdAt(now)
                .expiresAt(now.plus(jwtProperties.refreshTokenTtl()))
                .userAgent(client.userAgent())
                .ipAddress(client.ipAddress())
                .build());
        return new IssuedRefreshToken(token.getId(), token.getFamilyId(), raw, token.getExpiresAt(),
                token.isPersistent());
    }

    @Override
    @Transactional(noRollbackFor = UnauthorizedException.class)
    public RotationResult rotate(String rawToken, ClientInfo client) {
        if (rawToken == null || rawToken.isBlank()) {
            throw invalidToken();
        }
        Instant now = clock.instant();
        RefreshToken current = refreshTokenRepository.findByTokenHashForUpdate(Hashing.sha256Hex(rawToken))
                .orElseThrow(RefreshTokenServiceImpl::invalidToken);
        User user = current.getUser();

        if (current.isRevoked()) {
            boolean rotated = current.getRevokedReason() == RefreshTokenRevocationReason.ROTATED;
            boolean withinGrace = rotated && current.getRevokedAt() != null
                    && current.getRevokedAt().plus(jwtProperties.refreshRotationGracePeriod()).isAfter(now);
            if (withinGrace && user.isActive() && !current.isExpiredAt(now)) {
                // Concurrent refresh (e.g. two tabs) shortly after rotation: issue a sibling token in the same family.
                return new RotationResult(user, issue(user, current.getFamilyId(), current.isPersistent(), client));
            }
            if (rotated) {
                int revoked = refreshTokenRepository.revokeFamily(current.getFamilyId(),
                        RefreshTokenRevocationReason.REUSE_DETECTED, now);
                log.warn("Refresh token reuse detected; revoked {} token(s) in family {}", revoked, current.getFamilyId());
                auditLogService.record(AuditEventRequest.byUser(user.getId(), AuditActions.REFRESH_TOKEN_REUSE_DETECTED,
                        "USER", user.getId(), AuditOutcome.DENIED, Map.of("familyId", current.getFamilyId().toString())));
            }
            throw invalidToken();
        }
        if (current.isExpiredAt(now)) {
            throw invalidToken();
        }
        if (!user.isActive()) {
            refreshTokenRepository.revokeFamily(current.getFamilyId(), RefreshTokenRevocationReason.USER_DISABLED, now);
            throw invalidToken();
        }
        IssuedRefreshToken next = issue(user, current.getFamilyId(), current.isPersistent(), client);
        current.revoke(RefreshTokenRevocationReason.ROTATED, now, next.id());
        return new RotationResult(user, next);
    }

    @Override
    @Transactional
    public void revokeFamily(String rawToken, RefreshTokenRevocationReason reason) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        refreshTokenRepository.findByTokenHash(Hashing.sha256Hex(rawToken))
                .ifPresent(token -> refreshTokenRepository.revokeFamily(token.getFamilyId(), reason, clock.instant()));
    }

    @Override
    @Transactional
    public void revokeAllForUser(UUID userId, UUID exceptFamilyId, RefreshTokenRevocationReason reason) {
        refreshTokenRepository.revokeAllForUser(userId, exceptFamilyId, reason, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> familyOf(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return refreshTokenRepository.findByTokenHash(Hashing.sha256Hex(rawToken)).map(RefreshToken::getFamilyId);
    }

    @Override
    @Transactional
    public int purgeExpired(Instant cutoff) {
        return refreshTokenRepository.deleteExpiredBefore(cutoff);
    }

    private static UnauthorizedException invalidToken() {
        return new UnauthorizedException("invalid-refresh-token", "Your session has expired. Please sign in again.");
    }
}
