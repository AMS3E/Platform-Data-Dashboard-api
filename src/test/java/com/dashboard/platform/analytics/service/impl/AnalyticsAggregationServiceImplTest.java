package com.dashboard.platform.analytics.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.repository.AccountMetricRepository;
import com.dashboard.platform.analytics.support.DateRange;
import com.dashboard.platform.analytics.support.LiveRangeTotals;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.metric.entity.Aggregation;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * A YouTube channel page compares ten metrics, each a live YouTube total for the period and for the previous one. They
 * were asked for one after the other (about 20 requests, 5 to 10 seconds for a range not cached yet, 2026-12-01); the
 * comparisons now fetch them at the same time first.
 */
class AnalyticsAggregationServiceImplTest {

    @Test
    void liveTotalsOfSeveralMetricsAreFetchedAtTheSameTime() {
        AccountMetricRepository metrics = mock(AccountMetricRepository.class);
        PlatformIntegrationRegistry registry = mock(PlatformIntegrationRegistry.class);
        PlatformDataPolicy policy = mock(PlatformDataPolicy.class);
        when(registry.dataPolicy(PlatformCode.YOUTUBE)).thenReturn(policy);
        when(policy.derivedMetricsAllowed()).thenReturn(false);
        LiveRangeTotals live = mock(LiveRangeTotals.class);
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger mostAtOnce = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        when(live.fetch(any(), anyString(), any(), any(), anyString(), any(), any())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            mostAtOnce.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(150);
            } finally {
                inFlight.decrementAndGet();
            }
            return new MetricObservation(invocation.getArgument(4), PeriodType.DAY, invocation.getArgument(5),
                    invocation.getArgument(6), "", "", BigDecimal.TEN, AccessMode.AUTHORIZED, Set.of());
        });
        AnalyticsAggregationServiceImpl service = new AnalyticsAggregationServiceImpl(metrics,
                mock(MetricDefinitionService.class), registry, mock(PlatformAccountService.class), live);

        PlatformAccount account = mock(PlatformAccount.class);
        when(account.getId()).thenReturn(UUID.randomUUID());
        when(account.getPlatform()).thenReturn(PlatformCode.YOUTUBE);
        when(account.getAccessMode()).thenReturn(AccessMode.AUTHORIZED);
        when(account.getStatus()).thenReturn(AccountStatus.ACTIVE);
        when(account.analyticsDataVersion()).thenReturn(Instant.parse("2026-12-01T02:00:00Z"));
        List<MetricDefinition> definitions = IntStream.range(0, 5).mapToObj(i -> {
            MetricDefinition definition = mock(MetricDefinition.class);
            when(definition.getId()).thenReturn(i + 1);
            when(definition.getCode()).thenReturn("youtube.metric_" + i);
            when(definition.getAggregation()).thenReturn(Aggregation.SUM);
            return definition;
        }).toList();

        List<ComparisonResponse> result = service.compareAll(account, definitions,
                new DateRange(LocalDate.parse("2025-09-01"), LocalDate.parse("2025-09-30")), CompareMode.PREVIOUS_PERIOD);

        // One comparison per metric, in order, with the platform's own totals.
        assertThat(result).extracting(ComparisonResponse::metricCode)
                .containsExactly("youtube.metric_0", "youtube.metric_1", "youtube.metric_2", "youtube.metric_3",
                        "youtube.metric_4");
        assertThat(result).allSatisfy(c -> {
            assertThat(c.current().value()).isEqualByComparingTo("10");
            assertThat(c.previous().value()).isEqualByComparingTo("10");
        });
        // Five metrics × two periods were fetched together (at most LIVE_CONCURRENCY at a time), then read again by compare()
        // (from the cache in the application; this mock has none).
        assertThat(mostAtOnce.get()).isGreaterThan(1).isLessThanOrEqualTo(AnalyticsAggregationServiceImpl.LIVE_CONCURRENCY);
        assertThat(calls.get()).isEqualTo(20);
    }

    @Test
    void noPrefetchForAccountsWithoutUsableAuthorization() {
        PlatformIntegrationRegistry registry = mock(PlatformIntegrationRegistry.class);
        PlatformDataPolicy policy = mock(PlatformDataPolicy.class);
        when(registry.dataPolicy(PlatformCode.YOUTUBE)).thenReturn(policy);
        LiveRangeTotals live = mock(LiveRangeTotals.class);
        AnalyticsAggregationServiceImpl service = new AnalyticsAggregationServiceImpl(mock(AccountMetricRepository.class),
                mock(MetricDefinitionService.class), registry, mock(PlatformAccountService.class), live);
        PlatformAccount account = mock(PlatformAccount.class);
        when(account.getId()).thenReturn(UUID.randomUUID());
        when(account.getPlatform()).thenReturn(PlatformCode.YOUTUBE);
        when(account.getAccessMode()).thenReturn(AccessMode.AUTHORIZED);
        when(account.getStatus()).thenReturn(AccountStatus.NEEDS_REAUTH);
        MetricDefinition definition = mock(MetricDefinition.class);
        when(definition.getCode()).thenReturn("youtube.views");
        when(definition.getAggregation()).thenReturn(Aggregation.SUM);

        service.compareAll(account, List.of(definition, definition),
                new DateRange(LocalDate.parse("2025-09-01"), LocalDate.parse("2025-09-30")), CompareMode.PREVIOUS_PERIOD);

        org.mockito.Mockito.verifyNoInteractions(live);
    }
}
