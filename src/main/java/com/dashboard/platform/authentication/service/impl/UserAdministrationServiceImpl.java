package com.dashboard.platform.authentication.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authentication.dto.request.UpdateUserRolesRequest;
import com.dashboard.platform.authentication.dto.request.UpdateUserStatusRequest;
import com.dashboard.platform.authentication.dto.request.UserSearchRequest;
import com.dashboard.platform.authentication.dto.response.UserSummaryResponse;
import com.dashboard.platform.authentication.entity.RefreshTokenRevocationReason;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.entity.UserStatus;
import com.dashboard.platform.authentication.mapper.UserMapper;
import com.dashboard.platform.authentication.repository.UserRepository;
import com.dashboard.platform.authentication.service.RefreshTokenService;
import com.dashboard.platform.authentication.service.UserAdministrationService;
import com.dashboard.platform.authorization.Permissions;
import com.dashboard.platform.authorization.entity.Role;
import com.dashboard.platform.authorization.service.RoleService;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.response.PageResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserAdministrationServiceImpl implements UserAdministrationService {

    private static final Set<String> SORTABLE = Set.of("email", "displayName", "createdAt", "lastLoginAt", "status");

    private final UserRepository userRepository;
    private final RoleService roleService;
    private final RefreshTokenService refreshTokenService;
    private final UserMapper userMapper;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResponse<UserSummaryResponse> search(UserSearchRequest request, Pageable pageable) {
        Instant now = clock.instant();
        String pattern = request.q() == null || request.q().isBlank() ? null
                : "%" + escapeLike(request.q().trim().toLowerCase(java.util.Locale.ROOT)) + "%";
        return PageResponse.from(userRepository.search(pattern, request.status(), sanitize(pageable)),
                user -> userMapper.toUserSummaryResponse(user, now));
    }

    @Override
    @Transactional(readOnly = true)
    public UserSummaryResponse get(UUID userId) {
        return userMapper.toUserSummaryResponse(load(userId), clock.instant());
    }

    @Override
    @Transactional
    public UserSummaryResponse updateStatus(UUID userId, UpdateUserStatusRequest request, UUID actorId) {
        User user = load(userId);
        if (request.status() == UserStatus.DISABLED) {
            if (userId.equals(actorId)) {
                throw new ConflictException("cannot-disable-self", "You cannot disable your own account.");
            }
            if (user.hasRole(Permissions.ROLE_ADMIN) && user.isActive() && activeAdmins() <= 1) {
                throw new ConflictException("last-admin", "The last active administrator cannot be disabled.");
            }
        }
        UserStatus previous = user.getStatus();
        user.setStatus(request.status());
        userRepository.save(user);
        if (request.status() == UserStatus.DISABLED) {
            refreshTokenService.revokeAllForUser(userId, null, RefreshTokenRevocationReason.USER_DISABLED);
        }
        auditLogService.record(AuditEventRequest.byUser(actorId, AuditActions.USER_STATUS_CHANGED, "USER", userId,
                AuditOutcome.SUCCESS, Map.of("from", previous.name(), "to", request.status().name())));
        return userMapper.toUserSummaryResponse(user, clock.instant());
    }

    @Override
    @Transactional
    public UserSummaryResponse updateRoles(UUID userId, UpdateUserRolesRequest request, UUID actorId) {
        User user = load(userId);
        Set<Role> roles = roleService.resolveRoles(request.roles());
        boolean losesAdmin = user.hasRole(Permissions.ROLE_ADMIN)
                && roles.stream().noneMatch(r -> r.getCode().equals(Permissions.ROLE_ADMIN));
        if (losesAdmin && user.isActive() && activeAdmins() <= 1) {
            throw new ConflictException("last-admin", "The last active administrator must keep the ADMIN role.");
        }
        Set<String> previous = user.getRoles().stream().map(Role::getCode).collect(Collectors.toCollection(TreeSet::new));
        user.replaceRoles(roles);
        userRepository.save(user);
        auditLogService.record(AuditEventRequest.byUser(actorId, AuditActions.USER_ROLES_CHANGED, "USER", userId,
                AuditOutcome.SUCCESS, Map.of("from", previous,
                        "to", roles.stream().map(Role::getCode).collect(Collectors.toCollection(TreeSet::new)))));
        return userMapper.toUserSummaryResponse(user, clock.instant());
    }

    private long activeAdmins() {
        return userRepository.countByRoles_CodeAndStatus(Permissions.ROLE_ADMIN, UserStatus.ACTIVE);
    }

    private User load(UUID userId) {
        return userRepository.findWithRolesById(userId).orElseThrow(() -> new NotFoundException("User not found."));
    }

    /** Escapes LIKE wildcards in user input so they match literally. */
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Pageable sanitize(Pageable pageable) {
        Sort sort = Sort.by(pageable.getSort().stream().filter(o -> SORTABLE.contains(o.getProperty())).toList());
        if (sort.isUnsorted()) {
            sort = Sort.by(Sort.Direction.DESC, "createdAt");
        }
        return PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100), sort);
    }
}
