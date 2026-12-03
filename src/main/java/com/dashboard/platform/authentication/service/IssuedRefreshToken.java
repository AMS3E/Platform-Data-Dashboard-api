package com.dashboard.platform.authentication.service;

import java.time.Instant;
import java.util.UUID;

/** A newly issued refresh token. {@code value} is the raw token, delivered only via the HttpOnly cookie. */
public record IssuedRefreshToken(UUID id, UUID familyId, String value, Instant expiresAt) {

    @Override
    public String toString() {
        return "IssuedRefreshToken[id=" + id + ", familyId=" + familyId + ", value=***, expiresAt=" + expiresAt + "]";
    }
}
