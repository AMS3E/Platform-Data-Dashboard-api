package com.dashboard.platform.integration.spi;

import java.time.Instant;
import java.util.Set;

/**
 * Credentials returned by a platform. Values are {@link SecretValue}s; expiry fields are null when unknown or
 * when the token does not expire (e.g. Facebook Page tokens). {@code externalUserId} identifies the platform
 * account that granted access (Google {@code sub}, Meta user id, TikTok {@code open_id}).
 */
public record TokenSet(SecretValue accessToken, SecretValue refreshToken, Instant accessExpiresAt,
        Instant refreshExpiresAt, Set<String> grantedScopes, String externalUserId, String externalUserName) {

    public TokenSet {
        grantedScopes = grantedScopes == null ? Set.of() : Set.copyOf(grantedScopes);
    }

    public boolean hasRefreshToken() {
        return refreshToken != null;
    }

    public boolean accessExpiresWithin(java.time.Duration margin, Instant now) {
        return accessExpiresAt != null && accessExpiresAt.isBefore(now.plus(margin));
    }

    public TokenSet withIdentity(String userId, String userName) {
        return new TokenSet(accessToken, refreshToken, accessExpiresAt, refreshExpiresAt, grantedScopes, userId, userName);
    }
}
