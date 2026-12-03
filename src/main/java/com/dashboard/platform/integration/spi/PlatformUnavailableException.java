package com.dashboard.platform.integration.spi;

/** 5xx, timeout or connection failure; retried with exponential backoff. */
public class PlatformUnavailableException extends PlatformApiException {

    public PlatformUnavailableException(String message, String platformErrorCode, Throwable cause) {
        super(message, platformErrorCode, cause);
    }

    @Override
    public boolean isRetryable() {
        return true;
    }

    @Override
    public String errorCode() {
        return "PLATFORM_UNAVAILABLE";
    }
}
