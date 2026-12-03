package com.dashboard.platform.integration.spi;

import java.time.Instant;

/** A daily/hourly quota is exhausted; the job is re-queued for {@link #getResetAt()}. */
public class QuotaExhaustedException extends PlatformApiException {

    private final Instant resetAt;

    public QuotaExhaustedException(String message, Instant resetAt, String platformErrorCode) {
        super(message, platformErrorCode, null);
        this.resetAt = resetAt;
    }

    public Instant getResetAt() {
        return resetAt;
    }

    @Override
    public boolean isRetryable() {
        return true;
    }

    @Override
    public String errorCode() {
        return "QUOTA_EXHAUSTED";
    }
}
