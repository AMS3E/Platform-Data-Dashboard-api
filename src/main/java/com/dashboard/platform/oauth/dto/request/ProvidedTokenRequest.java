package com.dashboard.platform.oauth.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A token the owner created on the platform's own site (Facebook: a Business system user token). It is checked with
 * the platform, stored encrypted and never returned; {@link #toString()} hides it.
 */
public record ProvidedTokenRequest(
        @NotBlank(message = "Paste the token.")
        @Size(max = 2048, message = "This is longer than any Facebook token.")
        String accessToken) {

    @Override
    public String toString() {
        return "ProvidedTokenRequest[accessToken=***]";
    }
}
