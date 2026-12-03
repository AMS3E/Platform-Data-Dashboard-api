package com.dashboard.platform.common.exception;

import org.springframework.http.HttpStatus;

/** Also used for resources owned by another user, so their existence is not revealed. */
public class NotFoundException extends ApiException {

    public NotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, "not-found", message);
    }
}
