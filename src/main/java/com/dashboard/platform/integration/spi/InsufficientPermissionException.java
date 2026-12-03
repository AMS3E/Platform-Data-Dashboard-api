package com.dashboard.platform.integration.spi;

/** The token is valid but lacks a required scope, Page task or property permission. */
public class InsufficientPermissionException extends PlatformApiException {

    public InsufficientPermissionException(String message, String platformErrorCode, Throwable cause) {
        super(message, platformErrorCode, cause);
    }

    @Override
    public boolean isRetryable() {
        return false;
    }

    @Override
    public String errorCode() {
        return "PERMISSION_MISSING";
    }
}
