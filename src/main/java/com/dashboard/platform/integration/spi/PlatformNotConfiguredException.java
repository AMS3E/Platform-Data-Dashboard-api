package com.dashboard.platform.integration.spi;

/** The server lacks client credentials / API keys for this platform. */
public class PlatformNotConfiguredException extends PlatformApiException {

    public PlatformNotConfiguredException(String message) {
        super(message, null, null);
    }

    public PlatformNotConfiguredException(String message, String platformErrorCode) {
        super(message, platformErrorCode, null);
    }

    @Override
    public boolean isRetryable() {
        return false;
    }

    @Override
    public String errorCode() {
        return "PLATFORM_NOT_CONFIGURED";
    }
}
