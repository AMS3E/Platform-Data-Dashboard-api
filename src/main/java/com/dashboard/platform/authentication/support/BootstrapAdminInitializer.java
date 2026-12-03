package com.dashboard.platform.authentication.support;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.entity.UserStatus;
import com.dashboard.platform.authentication.repository.UserRepository;
import com.dashboard.platform.authorization.entity.Role;
import com.dashboard.platform.authorization.service.RoleService;
import com.dashboard.platform.common.validation.StrongPasswordValidator;
import com.dashboard.platform.config.AuthProperties;
import java.time.Clock;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bootstraps the first administrator from BOOTSTRAP_ADMIN_EMAIL (and BOOTSTRAP_ADMIN_PASSWORD):
 * <ul>
 *   <li>Empty database: creates the administrator account with that email and password.</li>
 *   <li>Users exist but no active administrator: grants the ADMIN role to the existing active user with that email
 *       (for installations where the owner registered before configuring an administrator). The password is
 *       neither needed nor changed.</li>
 *   <li>An active administrator exists: does nothing; roles are then managed in the dashboard.</li>
 * </ul>
 * Never overwrites credentials and never logs the password.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BootstrapAdminInitializer implements ApplicationRunner {

    private final AuthProperties authProperties;
    private final UserRepository userRepository;
    private final RoleService roleService;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AuthProperties.BootstrapAdmin admin = authProperties.bootstrapAdmin();
        if (admin.email() == null || admin.email().isBlank()) {
            return;
        }
        if (userRepository.count() > 0) {
            promoteExistingUser(admin.email().trim().toLowerCase(Locale.ROOT));
            return;
        }
        if (!admin.isConfigured()) {
            log.error("Bootstrap administrator NOT created: BOOTSTRAP_ADMIN_PASSWORD is required on an empty database.");
            return;
        }
        String password = admin.password();
        if (password.length() < 12 || StrongPasswordValidator.isCommon(password)) {
            log.error("Bootstrap administrator NOT created: BOOTSTRAP_ADMIN_PASSWORD must be at least 12 characters "
                    + "and not a common password.");
            return;
        }
        User user = User.builder()
                .email(admin.email().trim().toLowerCase(Locale.ROOT))
                .displayName(admin.displayName() == null || admin.displayName().isBlank()
                        ? "Administrator" : admin.displayName().trim())
                .passwordHash(passwordEncoder.encode(password))
                .passwordChangedAt(clock.instant())
                .roles(new java.util.HashSet<>(Set.of(roleService.adminRole())))
                .build();
        userRepository.save(user);
        auditLogService.record(AuditEventRequest.bySystem(AuditActions.BOOTSTRAP_ADMIN_CREATED, "USER", user.getId(),
                AuditOutcome.SUCCESS, Map.of()));
        log.info("Bootstrap administrator account created.");
    }

    /** Grants ADMIN to the configured existing user, only while the installation has no active administrator. */
    private void promoteExistingUser(String email) {
        String adminCode = roleService.adminRole().getCode();
        if (userRepository.countByRoles_CodeAndStatus(adminCode, UserStatus.ACTIVE) > 0) {
            return;
        }
        userRepository.findByEmail(email).ifPresentOrElse(user -> {
            if (user.getStatus() != UserStatus.ACTIVE) {
                log.warn("Bootstrap administrator NOT promoted: the configured user is disabled.");
                return;
            }
            Set<Role> roles = new HashSet<>(user.getRoles());
            roles.add(roleService.adminRole());
            user.replaceRoles(roles);
            userRepository.save(user);
            auditLogService.record(AuditEventRequest.bySystem(AuditActions.USER_ROLES_CHANGED, "USER", user.getId(),
                    AuditOutcome.SUCCESS, Map.of("reason", "bootstrap-admin-promotion",
                            "roles", roles.stream().map(Role::getCode).sorted().toList())));
            log.info("No administrator existed: the configured bootstrap user was granted the ADMIN role.");
        }, () -> log.warn("Bootstrap administrator NOT promoted: no user has the configured email."));
    }
}
