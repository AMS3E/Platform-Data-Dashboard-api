package com.dashboard.platform.integration.support.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Google token endpoint response (https://developers.google.com/identity/protocols/oauth2/web-server). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GoogleTokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("expires_in") Long expiresIn,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("refresh_token_expires_in") Long refreshTokenExpiresIn,
        @JsonProperty("scope") String scope,
        @JsonProperty("token_type") String tokenType) {

    @Override
    public String toString() {
        return "GoogleTokenResponse[accessToken=***, refreshToken=***, scope=" + scope + "]";
    }
}
