package com.dashboard.platform.common.exception;

import java.time.Duration;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Base class for errors returned to API callers as RFC 9457 problem details.
 * {@code code} is stable and documented; the message must be safe to show to end users.
 */
@Getter
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Duration retryAfter;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null, null);
    }

    public ApiException(HttpStatus status, String code, String message, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.retryAfter = retryAfter;
    }
}
