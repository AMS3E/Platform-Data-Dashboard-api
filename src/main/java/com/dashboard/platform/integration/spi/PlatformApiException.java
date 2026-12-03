package com.dashboard.platform.integration.spi;

/**
 * Base class for platform API failures. Subclasses carry the semantics the sync engine reacts to, so callers
 * never inspect platform-specific error codes. Messages must not contain tokens or response bodies.
 */
public abstract class PlatformApiException extends RuntimeException {

    private final String platformErrorCode;

    protected PlatformApiException(String message, String platformErrorCode, Throwable cause) {
        super(message, cause);
        this.platformErrorCode = platformErrorCode;
    }

    public String getPlatformErrorCode() {
        return platformErrorCode;
    }

    /** Whether retrying later may succeed. */
    public abstract boolean isRetryable();

    /** Stable code stored in sync_jobs.error_code. */
    public abstract String errorCode();
}
