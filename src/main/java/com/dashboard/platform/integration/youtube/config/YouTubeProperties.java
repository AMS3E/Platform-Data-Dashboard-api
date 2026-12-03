package com.dashboard.platform.integration.youtube.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * YouTube Data API v3 (public statistics with an API key), YouTube Analytics API v2 and YouTube Reporting API v1
 * (owner-authorized). Credentials come from YOUTUBE_API_KEY and GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET.
 *
 * @param maxVideos              most videos read per channel (newest first)
 * @param analyticsChunkDays     days per YouTube Analytics request for channel-level daily values
 * @param videoHistoryDays       days of per-video daily values kept (lifetime per-video values are always read)
 * @param videoBatchSize         videos per per-video Analytics request (at most 200: top-video reports return
 *                               at most 200 rows)
 * @param videoDayCellLimit      most video × day cells per per-video daily request, which bounds the response size
 * @param impressionsCtrScale    how the Reporting API writes click-through rates: AUTO detects it per report
 */
@ConfigurationProperties(prefix = "pdd.platforms.youtube")
public record YouTubeProperties(String apiKey, String clientId, String clientSecret, String authorizeUrl,
        String tokenUrl, String revokeUrl, String userinfoUrl, String dataApiBaseUrl, String analyticsApiBaseUrl,
        String reportingApiBaseUrl, int maxVideos, int analyticsChunkDays, int videoHistoryDays, int videoBatchSize,
        int videoDayCellLimit, CtrScale impressionsCtrScale) {

    public enum CtrScale {
        AUTO, RATIO, PERCENT
    }

    public YouTubeProperties {
        authorizeUrl = def(authorizeUrl, "https://accounts.google.com/o/oauth2/v2/auth");
        tokenUrl = def(tokenUrl, "https://oauth2.googleapis.com/token");
        revokeUrl = def(revokeUrl, "https://oauth2.googleapis.com/revoke");
        userinfoUrl = def(userinfoUrl, "https://openidconnect.googleapis.com/v1/userinfo");
        dataApiBaseUrl = def(dataApiBaseUrl, "https://www.googleapis.com/youtube/v3");
        analyticsApiBaseUrl = def(analyticsApiBaseUrl, "https://youtubeanalytics.googleapis.com/v2");
        reportingApiBaseUrl = def(reportingApiBaseUrl, "https://youtubereporting.googleapis.com/v1");
        maxVideos = maxVideos <= 0 ? 10_000 : maxVideos;
        analyticsChunkDays = analyticsChunkDays <= 0 ? 180 : analyticsChunkDays;
        videoHistoryDays = videoHistoryDays <= 0 ? 730 : videoHistoryDays;
        videoBatchSize = videoBatchSize <= 0 ? 200 : Math.min(videoBatchSize, 200);
        videoDayCellLimit = videoDayCellLimit <= 0 ? 20_000 : videoDayCellLimit;
        impressionsCtrScale = impressionsCtrScale == null ? CtrScale.AUTO : impressionsCtrScale;
    }

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    private static String def(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    @Override
    public String toString() {
        return "YouTubeProperties[clientId=" + clientId + ", apiKey=***, clientSecret=***]";
    }
}
