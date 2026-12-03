package com.dashboard.platform.integration.tiktok.service;

import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;

/**
 * TikTok Business accounts through the TikTok API for Business Accounts API (v1.3): the account holder authorizes
 * the app, and profile, daily and video metrics are read for that one account.
 */
public interface TikTokIntegrationService extends PlatformOAuthClient, PlatformAccountDiscoverer,
        PlatformMetricsCollector, PlatformDataPolicy {
}
