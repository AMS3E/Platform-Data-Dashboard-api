package com.dashboard.platform.common.exception;

import java.time.Duration;
import org.springframework.http.HttpStatus;

/** 503 with Retry-After, used when a platform quota is exhausted. */
public class ServiceUnavailableException extends ApiException {

    public ServiceUnavailableException(String code, String message, Duration retryAfter) {
        super(HttpStatus.SERVICE_UNAVAILABLE, code, message, retryAfter, null);
    }
}
