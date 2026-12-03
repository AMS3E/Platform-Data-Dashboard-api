package com.dashboard.platform.integration.service.impl;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformComponent;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;
import com.dashboard.platform.integration.spi.PublicAccountResolver;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Indexes the platform integration beans by platform. If several beans serve the same platform (e.g. a test
 * double), the first in Spring's order wins.
 */
@Service
public class PlatformIntegrationRegistryImpl implements PlatformIntegrationRegistry {

    private final Map<PlatformCode, PlatformOAuthClient> oauthClients;
    private final Map<PlatformCode, PlatformAccountDiscoverer> discoverers;
    private final Map<PlatformCode, PlatformMetricsCollector> collectors;
    private final Map<PlatformCode, PublicAccountResolver> publicResolvers;
    private final Map<PlatformCode, PlatformDataPolicy> policies;

    public PlatformIntegrationRegistryImpl(List<PlatformOAuthClient> oauthClients,
            List<PlatformAccountDiscoverer> discoverers, List<PlatformMetricsCollector> collectors,
            List<PublicAccountResolver> publicResolvers, List<PlatformDataPolicy> policies) {
        this.oauthClients = index(oauthClients);
        this.discoverers = index(discoverers);
        this.collectors = index(collectors);
        this.publicResolvers = index(publicResolvers);
        this.policies = index(policies);
    }

    private static <T extends PlatformComponent> Map<PlatformCode, T> index(List<T> components) {
        Map<PlatformCode, T> map = new EnumMap<>(PlatformCode.class);
        components.forEach(c -> map.putIfAbsent(c.platform(), c));
        return map;
    }

    @Override
    public PlatformOAuthClient oauthClient(PlatformCode platform) {
        return require(oauthClients, platform);
    }

    @Override
    public PlatformAccountDiscoverer discoverer(PlatformCode platform) {
        return require(discoverers, platform);
    }

    @Override
    public PlatformMetricsCollector collector(PlatformCode platform) {
        return require(collectors, platform);
    }

    @Override
    public Optional<PublicAccountResolver> publicResolver(PlatformCode platform) {
        return Optional.ofNullable(publicResolvers.get(platform));
    }

    @Override
    public PlatformDataPolicy dataPolicy(PlatformCode platform) {
        PlatformDataPolicy policy = policies.get(platform);
        return policy != null ? policy : new DefaultPolicy(platform);
    }

    @Override
    public boolean isConfigured(PlatformCode platform) {
        PlatformOAuthClient client = oauthClients.get(platform);
        return client != null && client.isConfigured();
    }

    @Override
    public boolean isImplemented(PlatformCode platform) {
        return oauthClients.containsKey(platform) || collectors.containsKey(platform);
    }

    private static <T> T require(Map<PlatformCode, T> map, PlatformCode platform) {
        T component = map.get(platform);
        if (component == null) {
            throw new ConflictException("platform-not-available",
                    platform.displayName() + " integration is not available on this server.");
        }
        return component;
    }

    private record DefaultPolicy(PlatformCode platform) implements PlatformDataPolicy {

        @Override
        public boolean isConfigured() {
            return false;
        }

        @Override
        public int settlingDays() {
            return 2;
        }

        @Override
        public Duration maxHistory() {
            return Duration.ofDays(730);
        }
    }
}
