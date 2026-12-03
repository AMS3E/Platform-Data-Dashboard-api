package com.dashboard.platform.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Per-IP limits for the unauthenticated authentication endpoints. */
@ConfigurationProperties(prefix = "pdd.security.rate-limit")
public record RateLimitProperties(int loginPerMinute, int registerPerHour, int refreshPerMinute) {

    public RateLimitProperties {
        if (loginPerMinute <= 0) {
            loginPerMinute = 10;
        }
        if (registerPerHour <= 0) {
            registerPerHour = 5;
        }
        if (refreshPerMinute <= 0) {
            refreshPerMinute = 30;
        }
    }
}
