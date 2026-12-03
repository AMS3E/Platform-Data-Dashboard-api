package com.dashboard.platform.dashboard.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.service.AnalyticsAggregationService;
import com.dashboard.platform.analytics.support.DateRange;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.dashboard.dto.response.OverviewResponse;
import com.dashboard.platform.dashboard.dto.response.PlatformOverviewResponse;
import com.dashboard.platform.dashboard.service.DashboardService;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardServiceImpl implements DashboardService {

    private final PlatformAccountService accountService;
    private final MetricDefinitionService metricDefinitionService;
    private final AnalyticsAggregationService aggregationService;

    @Override
    public OverviewResponse overview(UUID ownerUserId, ComparisonQueryRequest request) {
        DateRange range = new DateRange(request.from(), request.to());
        CompareMode mode = request.compare() == null ? CompareMode.PREVIOUS_PERIOD : request.compare();
        Map<PlatformCode, List<PlatformAccount>> byPlatform = new EnumMap<>(PlatformCode.class);
        accountService.listOwned(ownerUserId, request.platforms()).stream()
                .filter(a -> request.accountIds() == null || request.accountIds().isEmpty()
                        || request.accountIds().contains(a.getId()))
                .forEach(a -> byPlatform.computeIfAbsent(a.getPlatform(), p -> new ArrayList<>()).add(a));

        List<PlatformOverviewResponse> platforms = new ArrayList<>();
        byPlatform.forEach((platform, accounts) -> {
            List<MetricDefinition> headline = metricDefinitionService.headlineMetrics(platform);
            List<ComparisonResponse> kpis = new ArrayList<>();
            for (PlatformAccount account : accounts) {
                kpis.addAll(aggregationService.compareAll(account,
                        headline.stream().filter(definition -> accessible(account, definition)).toList(), range, mode));
            }
            platforms.add(new PlatformOverviewResponse(platform, accounts.size(), kpis));
        });
        return new OverviewResponse(range.from(), range.to(), mode, platforms);
    }

    /** Public-only accounts can only show metrics that do not require authorization. */
    private static boolean accessible(PlatformAccount account, MetricDefinition definition) {
        return account.getAccessMode() == com.dashboard.platform.common.domain.AccessMode.AUTHORIZED
                || definition.getAccessRequirement() == com.dashboard.platform.common.domain.AccessMode.PUBLIC;
    }
}
