package com.dashboard.platform.integration.service;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;
import com.dashboard.platform.integration.spi.PublicAccountResolver;
import java.util.Optional;

/** Looks up the platform integrations registered as Spring beans, by platform. */
public interface PlatformIntegrationRegistry {

    PlatformOAuthClient oauthClient(PlatformCode platform);

    PlatformAccountDiscoverer discoverer(PlatformCode platform);

    PlatformMetricsCollector collector(PlatformCode platform);

    Optional<PublicAccountResolver> publicResolver(PlatformCode platform);

    PlatformDataPolicy dataPolicy(PlatformCode platform);

    /** True when an integration exists for the platform and its credentials are configured. */
    boolean isConfigured(PlatformCode platform);

    boolean isImplemented(PlatformCode platform);
}
