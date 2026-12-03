package com.dashboard.platform.common.exception;

import org.springframework.http.HttpStatus;

/** A platform returned an error that cannot be recovered from during a synchronous request. */
public class UpstreamException extends ApiException {

    public UpstreamException(String code, String message, Throwable cause) {
        super(HttpStatus.BAD_GATEWAY, code, message, null, cause);
    }
}
