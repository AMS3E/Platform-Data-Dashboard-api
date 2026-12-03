package com.dashboard.platform.integration.ga4.service;

import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;

/**
 * Google Analytics 4 properties: Google OAuth (analytics.readonly), property discovery through the Admin API and
 * reports through the Data API. Non-additive metrics (users, rates, averages) are queried for each exact range.
 */
public interface GoogleAnalyticsIntegrationService extends PlatformOAuthClient, PlatformAccountDiscoverer,
        PlatformMetricsCollector, PlatformDataPolicy {
}
