package com.dashboard.platform.analytics.support;

import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.common.domain.PlatformCode;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Live range totals from the platform (non-additive metrics, YouTube totals), cached for an hour so dashboards do
 * not repeatedly spend API quota. Failures degrade to "not available" instead of breaking the page.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveRangeTotals {

    private final PlatformIntegrationRegistry registry;

    /**
     * @param dataVersion the account's last successful sync: part of the cache key, so totals cached before a sync are
     *                    never served after it (they simply expire)
     */
    @Cacheable(cacheNames = "rangeTotals",
            key = "#accountId + ':' + #dataVersion + ':' + #metricCode + ':' + #from + ':' + #to", unless = "#result == null")
    public MetricObservation fetch(UUID accountId, String dataVersion, PlatformCode platform, AccountContext context,
            String metricCode, LocalDate from, LocalDate to) {
        if (!registry.isImplemented(platform)) {
            return null;
        }
        try {
            Optional<MetricObservation> value = registry.collector(platform).queryRangeTotal(context, metricCode, from, to);
            return value.orElse(null);
        } catch (PlatformApiException e) {
            log.debug("Live range total unavailable for {} {}: {}", platform, metricCode, e.getClass().getSimpleName());
            return null;
        }
    }
}
