package com.dashboard.platform.common.exception;

import org.springframework.http.HttpStatus;

/** Business-level validation failure for one request field, rendered like Bean Validation errors. */
public class FieldValidationException extends ApiException {

    private final String field;

    public FieldValidationException(String field, String message) {
        super(HttpStatus.BAD_REQUEST, "validation-failed", message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
