package com.dashboard.platform.integration.spi;

import java.time.Duration;

/** The platform throttled the request; retry after {@link #getRetryAfter()}. */
public class RateLimitedException extends PlatformApiException {

    private final Duration retryAfter;

    public RateLimitedException(String message, Duration retryAfter, String platformErrorCode) {
        super(message, platformErrorCode, null);
        this.retryAfter = retryAfter == null ? Duration.ofMinutes(1) : retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }

    @Override
    public boolean isRetryable() {
        return true;
    }

    @Override
    public String errorCode() {
        return "RATE_LIMITED";
    }
}
