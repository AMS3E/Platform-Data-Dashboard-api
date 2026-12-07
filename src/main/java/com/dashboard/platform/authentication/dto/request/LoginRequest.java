package com.dashboard.platform.authentication.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Sign-in. {@code rememberMe} is optional for older clients: without it the session survives a browser restart,
 * as before; {@code false} gives a browser-session refresh cookie.
 */
public record LoginRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 128) String password,
        Boolean rememberMe) {

    public boolean persistentSession() {
        return rememberMe == null || rememberMe;
    }

    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password=***, rememberMe=" + rememberMe + "]";
    }
}
