package com.dashboard.platform.integration.ga4.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Google Analytics 4 settings: Admin API v1beta (property discovery) and Data API v1beta (reports). The OAuth
 * client is the same Google Cloud client as YouTube (GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET).
 *
 * <p>{@code dataApiReadTimeout}: how long one Data API report may take. A year of date × landing page rows on a
 * busy property takes Google well over 30 seconds (the default for other platform calls); Google's own Data API
 * client libraries allow 60 seconds, so the default here is 2 minutes.
 */
@ConfigurationProperties(prefix = "pdd.platforms.google-analytics")
public record GoogleAnalyticsProperties(String clientId, String clientSecret, String authorizeUrl, String tokenUrl,
        String revokeUrl, String userinfoUrl, String adminApiBaseUrl, String dataApiBaseUrl, int maxProperties,
        int maxPages, int reportChunkDays, int contentWindowDays, Duration dataApiReadTimeout) {

    public GoogleAnalyticsProperties {
        dataApiReadTimeout = dataApiReadTimeout == null || dataApiReadTimeout.isNegative() || dataApiReadTimeout.isZero()
                ? Duration.ofMinutes(2) : dataApiReadTimeout;
        authorizeUrl = def(authorizeUrl, "https://accounts.google.com/o/oauth2/v2/auth");
        tokenUrl = def(tokenUrl, "https://oauth2.googleapis.com/token");
        revokeUrl = def(revokeUrl, "https://oauth2.googleapis.com/revoke");
        userinfoUrl = def(userinfoUrl, "https://openidconnect.googleapis.com/v1/userinfo");
        adminApiBaseUrl = def(adminApiBaseUrl, "https://analyticsadmin.googleapis.com/v1beta");
        dataApiBaseUrl = def(dataApiBaseUrl, "https://analyticsdata.googleapis.com/v1beta");
        maxProperties = maxProperties <= 0 ? 100 : maxProperties;
        maxPages = maxPages <= 0 ? 100 : maxPages;
        reportChunkDays = reportChunkDays <= 0 ? 365 : reportChunkDays;
        contentWindowDays = contentWindowDays <= 0 ? 28 : contentWindowDays;
    }

    private static String def(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @Override
    public String toString() {
        return "GoogleAnalyticsProperties[clientId=" + clientId + ", clientSecret=***]";
    }
}
