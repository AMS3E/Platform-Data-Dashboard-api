package com.dashboard.platform.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application sign-in settings.
 *
 * @param registrationEnabled self-registration switch (decision D2)
 * @param maxFailedAttempts   failed sign-ins before the account is temporarily locked
 * @param lockoutDuration     how long the account stays locked
 * @param bootstrapAdmin      first administrator, created at startup only when no user exists
 */
@ConfigurationProperties(prefix = "pdd.auth")
public record AuthProperties(boolean registrationEnabled, int maxFailedAttempts, Duration lockoutDuration,
        BootstrapAdmin bootstrapAdmin) {

    public AuthProperties {
        if (maxFailedAttempts <= 0) {
            maxFailedAttempts = 5;
        }
        if (lockoutDuration == null) {
            lockoutDuration = Duration.ofMinutes(15);
        }
        if (bootstrapAdmin == null) {
            bootstrapAdmin = new BootstrapAdmin(null, null, "Administrator");
        }
    }

    public record BootstrapAdmin(String email, String password, String displayName) {

        public boolean isConfigured() {
            return email != null && !email.isBlank() && password != null && !password.isBlank();
        }
    }
}
