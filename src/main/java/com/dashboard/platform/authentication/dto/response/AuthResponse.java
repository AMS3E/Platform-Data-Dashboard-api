package com.dashboard.platform.authentication.dto.response;

import java.time.Instant;

/** Sign-in result. The refresh token is never in the body: it is set as an HttpOnly cookie. */
public record AuthResponse(String accessToken, String tokenType, Instant accessTokenExpiresAt,
        CurrentUserResponse user) {

    @Override
    public String toString() {
        return "AuthResponse[accessToken=***, tokenType=" + tokenType + ", expiresAt=" + accessTokenExpiresAt + "]";
    }
}
