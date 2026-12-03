package com.dashboard.platform.oauth.dto.request;

/**
 * Query parameters of a platform OAuth redirect. {@code code} is used by Google, Meta and TikTok Login Kit;
 * {@code authCode} ({@code auth_code}) is accepted for platforms that name it so. {@code scope} holds the granted scopes
 * when the platform reports them ({@code scope}, or TikTok's {@code scopes}); {@code error} is present when the owner
 * denied consent. {@code errorReason} is Facebook's
 * {@code error_reason} (for example {@code user_denied} when the person cancelled the dialog).
 */
public record OAuthCallbackRequest(String state, String code, String authCode, String scope, String error,
        String errorDescription, String errorReason) {

    public String authorizationCode() {
        return code != null && !code.isBlank() ? code : authCode;
    }

    @Override
    public String toString() {
        return "OAuthCallbackRequest[state=***, code=***, error=" + error + "]";
    }
}
