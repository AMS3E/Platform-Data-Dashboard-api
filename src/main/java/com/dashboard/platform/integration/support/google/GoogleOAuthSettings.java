package com.dashboard.platform.integration.support.google;

/** Google OAuth 2.0 endpoints and client credentials (shared by the YouTube and GA4 integrations). */
public record GoogleOAuthSettings(String clientId, String clientSecret, String authorizeUrl, String tokenUrl,
        String revokeUrl, String userinfoUrl) {

    public boolean isConfigured() {
        return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
    }

    @Override
    public String toString() {
        return "GoogleOAuthSettings[clientId=" + clientId + ", clientSecret=***]";
    }
}
