package com.dashboard.platform.integration.spi;

/** The platform rejected the credentials (expired, revoked, password changed). Re-authorization is required. */
public class TokenInvalidException extends PlatformApiException {

    private final boolean revoked;

    public TokenInvalidException(String message, boolean revoked) {
        this(message, revoked, null, null);
    }

    public TokenInvalidException(String message, boolean revoked, String platformErrorCode, Throwable cause) {
        super(message, platformErrorCode, cause);
        this.revoked = revoked;
    }

    public boolean isRevoked() {
        return revoked;
    }

    @Override
    public boolean isRetryable() {
        return false;
    }

    @Override
    public String errorCode() {
        return "TOKEN_INVALID";
    }
}
