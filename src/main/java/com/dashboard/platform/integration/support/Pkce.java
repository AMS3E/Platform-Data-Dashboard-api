package com.dashboard.platform.integration.support;

import com.dashboard.platform.common.util.SecureTokens;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;

/** RFC 7636 PKCE helpers (S256). */
public final class Pkce {

    private Pkce() {
    }

    /** 64-character verifier (48 random bytes, base64url). */
    public static String newVerifier() {
        return SecureTokens.randomUrlSafe(48);
    }

    /** RFC 7636 S256: base64url (no padding) of the verifier's SHA-256. */
    public static String s256Challenge(String verifier) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
    }

    /**
     * TikTok's S256 variant: lowercase hex of the verifier's SHA-256 (TikTok Login Kit for Desktop: "You must use hex
     * encoding of SHA256 to generate the code challenge from the code verifier").
     */
    public static String hexS256Challenge(String verifier) {
        return HexFormat.of().formatHex(sha256(verifier));
    }

    private static byte[] sha256(String verifier) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
