package com.dashboard.platform.common.util;

import java.security.SecureRandom;
import java.util.Base64;

/** Cryptographically random, URL-safe tokens (refresh tokens, OAuth state, PKCE verifiers). */
public final class SecureTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private SecureTokens() {
    }

    public static String randomUrlSafe(int byteLength) {
        byte[] bytes = new byte[byteLength];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }
}
