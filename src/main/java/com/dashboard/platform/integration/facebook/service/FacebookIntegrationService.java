package com.dashboard.platform.integration.facebook.service;

import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;
import java.util.Optional;

/**
 * Facebook Pages integration (Meta Graph API): Facebook Login with long-lived user tokens, Page discovery with
 * per-Page tokens, Page and post insights (views/viewers replace the removed impressions/reach metrics).
 */
public interface FacebookIntegrationService extends PlatformOAuthClient, PlatformAccountDiscoverer,
        PlatformMetricsCollector, PlatformDataPolicy {

    /**
     * Verifies a Meta {@code signed_request} (HMAC-SHA256 with the app secret) from the deauthorize or data-deletion
     * callback and returns the Facebook user id it refers to.
     */
    Optional<String> verifySignedRequest(String signedRequest);
}
