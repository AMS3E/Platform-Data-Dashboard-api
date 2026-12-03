package com.dashboard.platform.common.exception;

import java.time.Duration;
import org.springframework.http.HttpStatus;

public class AccountLockedException extends ApiException {

    public AccountLockedException(Duration retryAfter) {
        super(HttpStatus.LOCKED, "account-locked",
                "Too many failed sign-in attempts. Try again later.", retryAfter, null);
    }
}
