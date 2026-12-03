package com.dashboard.platform.integration.spi;

/** The response did not match the documented contract (the API probably changed) or a request was rejected. */
public class PlatformContractException extends PlatformApiException {

    public PlatformContractException(String message, String platformErrorCode, Throwable cause) {
        super(message, platformErrorCode, cause);
    }

    @Override
    public boolean isRetryable() {
        return false;
    }

    @Override
    public String errorCode() {
        return "PLATFORM_CONTRACT";
    }
}
