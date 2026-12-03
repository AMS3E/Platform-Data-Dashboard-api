package com.dashboard.platform.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT and refresh-token settings. {@code secret} is a Base64-encoded HMAC-SHA256 key of at least 256 bits and
 * must come from the environment (JWT_SECRET) or a secret manager; it is never logged or returned.
 */
@ConfigurationProperties(prefix = "pdd.security.jwt")
public record JwtProperties(String secret, String issuer, String audience, Duration accessTokenTtl,
        Duration refreshTokenTtl, Duration refreshRotationGracePeriod, String refreshCookieName,
        boolean cookieSecure) {

    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "platform-dashboard";
        }
        if (audience == null || audience.isBlank()) {
            audience = "platform-dashboard-api";
        }
        if (accessTokenTtl == null) {
            accessTokenTtl = Duration.ofMinutes(15);
        }
        if (refreshTokenTtl == null) {
            refreshTokenTtl = Duration.ofDays(7);
        }
        if (refreshRotationGracePeriod == null) {
            refreshRotationGracePeriod = Duration.ofSeconds(30);
        }
        if (refreshCookieName == null || refreshCookieName.isBlank()) {
            refreshCookieName = "pdd_refresh";
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[issuer=" + issuer + ", audience=" + audience + ", secret=***]";
    }
}
