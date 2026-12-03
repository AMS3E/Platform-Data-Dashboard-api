package com.dashboard.platform.analytics.support;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.integration.spi.PlatformApiException;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/** Live audience breakdowns, cached per account and range so dashboards don't spend platform quota on every view. */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveAudience {

    private final PlatformIntegrationRegistry registry;

    /** @param dataVersion the account's last successful sync: a sync makes earlier cached breakdowns unused. */
    @Cacheable(cacheNames = "audience", key = "#accountId + ':' + #dataVersion + ':' + #from + ':' + #to",
            unless = "#result == null")
    public AudienceReport fetch(UUID accountId, String dataVersion, PlatformCode platform, AccountContext context,
            LocalDate from, LocalDate to) {
        if (!registry.isImplemented(platform)) {
            return null;
        }
        try {
            return registry.collector(platform).audience(context, from, to).orElse(null);
        } catch (PlatformApiException e) {
            log.debug("Audience unavailable for {} {}: {}", platform, accountId, e.getClass().getSimpleName());
            return null;
        }
    }
}
