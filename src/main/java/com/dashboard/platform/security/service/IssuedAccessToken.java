package com.dashboard.platform.security.service;

import java.time.Instant;

public record IssuedAccessToken(String value, Instant expiresAt) {

    @Override
    public String toString() {
        return "IssuedAccessToken[value=***, expiresAt=" + expiresAt + "]";
    }
}
