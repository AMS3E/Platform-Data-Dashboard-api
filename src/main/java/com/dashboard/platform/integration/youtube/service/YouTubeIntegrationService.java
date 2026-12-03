package com.dashboard.platform.integration.youtube.service;

import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;

/**
 * YouTube integration: Google OAuth 2.0 (PKCE), channel discovery ({@code channels.list mine=true}), public
 * statistics (Data API v3) and owner-authorized analytics (YouTube Analytics API v2), under the YouTube API
 * Services Developer Policies (30-day public storage, no derived metrics, purge on revocation).
 */
public interface YouTubeIntegrationService extends PlatformOAuthClient, PlatformAccountDiscoverer,
        PlatformMetricsCollector, PlatformDataPolicy {
}
