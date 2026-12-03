package com.dashboard.platform.common.exception;

import java.time.Duration;
import org.springframework.http.HttpStatus;

public class TooManyRequestsException extends ApiException {

    public TooManyRequestsException(Duration retryAfter) {
        super(HttpStatus.TOO_MANY_REQUESTS, "too-many-requests",
                "Too many requests. Please wait and try again.", retryAfter, null);
    }
}
