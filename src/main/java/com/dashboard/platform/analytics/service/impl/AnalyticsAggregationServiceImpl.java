package com.dashboard.platform.analytics.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.dto.response.PeriodValueResponse;
import com.dashboard.platform.analytics.entity.AccountMetric;
import com.dashboard.platform.analytics.repository.AccountMetricRepository;
import com.dashboard.platform.analytics.service.AnalyticsAggregationService;
import com.dashboard.platform.analytics.support.ComparisonPeriods;
import com.dashboard.platform.analytics.support.DateRange;
import com.dashboard.platform.analytics.support.LiveRangeTotals;
import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.math.RoundingMode;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalyticsAggregationServiceImpl implements AnalyticsAggregationService {

    static final double MIN_COMPARABLE_COVERAGE = 0.8;
    static final String YOUTUBE_POLICY_REASON =
            "Not shown: YouTube policy does not allow change values calculated by this dashboard.";
    private static final int SNAPSHOT_TOLERANCE_DAYS = 3;
    /** Upper bound that accepts the newest stored snapshot (snapshots are dated today at the latest). */
    private static final LocalDate LATEST_SNAPSHOT = LocalDate.of(9999, 12, 31);

    private final AccountMetricRepository metricRepository;
    private final MetricDefinitionService metricDefinitionService;
    private final PlatformIntegrationRegistry registry;
    private final PlatformAccountService accountService;
    private final LiveRangeTotals liveRangeTotals;

    @Override
    public PeriodValueResponse rangeValue(PlatformAccount account, MetricDefinition definition, DateRange range) {
        return switch (definition.getAggregation()) {
            case SUM -> {
                if (!registry.dataPolicy(account.getPlatform()).derivedMetricsAllowed()) {
                    // Policy-restricted platforms (YouTube): use the platform's own total for this exact range.
                    Optional<PeriodValueResponse> live = live(account, definition, range);
                    if (live.isPresent()) {
                        yield live.get();
                    }
                }
                yield sumDaily(account, definition, range);
            }
            case LAST -> lastSnapshot(account, definition, range);
            case NON_ADDITIVE -> nonAdditive(account, definition, range);
            case RATIO -> ratio(account, definition, range);
        };
    }

    @Override
    public ComparisonResponse compare(PlatformAccount account, MetricDefinition definition, DateRange range,
            CompareMode mode) {
        PeriodValueResponse current = rangeValue(account, definition, range);
        Optional<DateRange> previousRange = ComparisonPeriods.previous(range, mode);
        PeriodValueResponse previous = previousRange.map(r -> rangeValue(account, definition, r)).orElse(null);
        if (previous != null && account.getHistoryAvailableFrom() != null
                && previousRange.get().from().isBefore(account.getHistoryAvailableFrom())) {
            previous = withFlag(previous, QualityFlag.PREVIOUS_PERIOD_BEFORE_HISTORY);
        }

        BigDecimal absolute = null;
        BigDecimal percent = null;
        String reason = null;
        boolean derivedAllowed = registry.dataPolicy(account.getPlatform()).derivedMetricsAllowed();
        if (previous == null) {
            reason = mode == null || mode == CompareMode.NONE ? null : "No comparison period.";
        } else if (!derivedAllowed) {
            reason = YOUTUBE_POLICY_REASON;
            current = withFlag(current, QualityFlag.DERIVED_VALUE_SUPPRESSED);
        } else if (current.value() == null || previous.value() == null) {
            reason = "No data for one of the periods, so no change is shown.";
        } else if (current.coverage() < MIN_COMPARABLE_COVERAGE || previous.coverage() < MIN_COMPARABLE_COVERAGE) {
            reason = "Not enough data in one of the periods to compare reliably.";
        } else {
            absolute = current.value().subtract(previous.value());
            if (previous.value().signum() == 0) {
                reason = "The previous value is zero, so a percentage change is undefined.";
            } else {
                percent = absolute.multiply(BigDecimal.valueOf(100))
                        .divide(previous.value().abs(), 2, RoundingMode.HALF_UP);
            }
        }
        return new ComparisonResponse(account.getId(), account.getDisplayName(), definition.getCode(),
                definition.getDisplayName(), account.getPlatform(), definition.getUnit(),
                mode == null ? CompareMode.NONE : mode, current, previous, absolute, percent, reason);
    }

    @Override
    public List<ComparisonResponse> compareAll(PlatformAccount account, List<MetricDefinition> definitions,
            DateRange range, CompareMode mode) {
        prefetchLive(account, definitions, range, mode);
        return definitions.stream().map(d -> compare(account, d, range, mode)).toList();
    }

    /** At most this many live requests to one platform at the same time. */
    static final int LIVE_CONCURRENCY = 10;
    /** How long the comparisons wait for the live values before carrying on (each is then asked for on its own). */
    static final java.time.Duration LIVE_PREFETCH_TIMEOUT = java.time.Duration.ofSeconds(20);

    /**
     * Fetches the live range totals these comparisons will need (YouTube's totals, and averages or unique counts of an
     * exact range on YouTube and Google Analytics) at the same time, so a page waits for about one platform round trip
     * instead of one per metric and period: a YouTube channel page asked for some 20 one after the other (5 to 10
     * seconds for a range not cached yet, 2026-12-01). Still one metric per request: YouTube ends a multi-metric response
     * on the newest day every requested metric has processed. The values land in the cache that {@link #compare} reads;
     * one that failed is asked for again there.
     */
    private void prefetchLive(PlatformAccount account, List<MetricDefinition> definitions, DateRange range,
            CompareMode mode) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED
                || (account.getStatus() != AccountStatus.ACTIVE && account.getStatus() != AccountStatus.SYNC_FAILING)) {
            return;
        }
        boolean derivedAllowed = registry.dataPolicy(account.getPlatform()).derivedMetricsAllowed();
        List<DateRange> ranges = new java.util.ArrayList<>(List.of(range));
        ComparisonPeriods.previous(range, mode).ifPresent(ranges::add);
        List<java.util.Map.Entry<MetricDefinition, DateRange>> needed = new java.util.ArrayList<>();
        for (MetricDefinition definition : definitions) {
            for (DateRange r : ranges) {
                boolean live = switch (definition.getAggregation()) {
                    case SUM -> !derivedAllowed;
                    case NON_ADDITIVE -> metricRepository
                            .findFirstByPlatformAccountIdAndMetricDefinitionIdAndPeriodStartAndPeriodEndAndDimensionKey(
                                    account.getId(), definition.getId(), r.from(), r.to(), "").isEmpty();
                    default -> false;
                };
                if (live) {
                    needed.add(java.util.Map.entry(definition, r));
                }
            }
        }
        if (needed.size() < 2) {
            return;
        }
        var context = accountService.toContext(account);
        String version = String.valueOf(account.analyticsDataVersion());
        java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(LIVE_CONCURRENCY);
        // Not closed with try-with-resources: closing waits for every request, also one that outlives the deadline. A
        // late one finishes on its own and still fills the cache.
        var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<java.util.concurrent.Future<?>> futures = needed.stream().<java.util.concurrent.Future<?>>map(n ->
                    executor.submit(() -> {
                        slots.acquireUninterruptibly();
                        try {
                            liveRangeTotals.fetch(account.getId(), version, account.getPlatform(), context,
                                    n.getKey().getCode(), n.getValue().from(), n.getValue().to());
                        } finally {
                            slots.release();
                        }
                    })).toList();
            long deadline = System.nanoTime() + LIVE_PREFETCH_TIMEOUT.toNanos();
            for (java.util.concurrent.Future<?> future : futures) {
                try {
                    future.get(Math.max(0, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                    // Not cached: compare() asks for it on its own (and degrades to "not available" as before).
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        } finally {
            executor.shutdown();
        }
    }

    private PeriodValueResponse sumDaily(PlatformAccount account, MetricDefinition definition, DateRange range) {
        List<AccountMetric> rows = dailyRows(account, definition, range);
        if (rows.isEmpty()) {
            return new PeriodValueResponse(range.from(), range.to(), null, 0, Set.of());
        }
        BigDecimal sum = rows.stream().map(AccountMetric::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        double coverage = rows.stream().map(AccountMetric::getPeriodStart).distinct().count() / (double) range.days();
        Set<QualityFlag> flags = flagsOf(rows);
        if (coverage < 1) {
            flags.add(QualityFlag.PARTIAL_DATA);
        }
        return new PeriodValueResponse(range.from(), range.to(), sum, Math.min(1, coverage), flags);
    }

    /**
     * Latest snapshot at the end of the range. A snapshot captured the day after the range end is accepted, because
     * collection runs during the day: this morning's capture is the closest measurement of last night's value. A range
     * that reaches the newest day with released daily analytics (date presets end there, decision #68) shows the
     * latest retrieved count: nothing newer exists in the analytics, and current statistics must not look days old.
     */
    private PeriodValueResponse lastSnapshot(PlatformAccount account, MetricDefinition definition, DateRange range) {
        LocalDate released = account.getDataAvailableThrough();
        LocalDate upper = released != null && !range.to().isBefore(released) ? LATEST_SNAPSHOT : range.to().plusDays(1);
        return metricRepository
                .findFirstByPlatformAccountIdAndMetricDefinitionIdAndPeriodTypeAndDimensionKeyAndPeriodStartBetweenOrderByPeriodStartDesc(
                        account.getId(), definition.getId(), PeriodType.INSTANT, "",
                        range.to().minusDays(SNAPSHOT_TOLERANCE_DAYS), upper)
                .map(m -> new PeriodValueResponse(range.from(), range.to(), m.getValue(), 1, flagsOf(List.of(m))))
                .orElseGet(() -> new PeriodValueResponse(range.from(), range.to(), null, 0,
                        EnumSet.of(QualityFlag.NO_SNAPSHOT)));
    }

    private PeriodValueResponse nonAdditive(PlatformAccount account, MetricDefinition definition, DateRange range) {
        Optional<AccountMetric> exact = metricRepository
                .findFirstByPlatformAccountIdAndMetricDefinitionIdAndPeriodStartAndPeriodEndAndDimensionKey(
                        account.getId(), definition.getId(), range.from(), range.to(), "");
        if (exact.isPresent()) {
            return new PeriodValueResponse(range.from(), range.to(), exact.get().getValue(), 1, flagsOf(List.of(exact.get())));
        }
        return live(account, definition, range).orElseGet(() -> new PeriodValueResponse(range.from(), range.to(),
                null, 0, EnumSet.of(QualityFlag.NOT_AVAILABLE_FOR_RANGE)));
    }

    private PeriodValueResponse ratio(PlatformAccount account, MetricDefinition definition, DateRange range) {
        Optional<MetricDefinition> numerator = metricDefinitionService.find(account.getPlatform(), definition.getNumeratorCode());
        Optional<MetricDefinition> denominator = metricDefinitionService.find(account.getPlatform(), definition.getDenominatorCode());
        if (numerator.isEmpty() || denominator.isEmpty()) {
            return new PeriodValueResponse(range.from(), range.to(), null, 0, EnumSet.of(QualityFlag.NOT_AVAILABLE_FOR_RANGE));
        }
        PeriodValueResponse num = sumDaily(account, numerator.get(), range);
        PeriodValueResponse den = sumDaily(account, denominator.get(), range);
        if (num.value() == null || den.value() == null || den.value().signum() == 0) {
            return new PeriodValueResponse(range.from(), range.to(), null, Math.min(num.coverage(), den.coverage()),
                    union(num.flags(), den.flags()));
        }
        return new PeriodValueResponse(range.from(), range.to(), num.value().divide(den.value(), 6, RoundingMode.HALF_UP),
                Math.min(num.coverage(), den.coverage()), union(num.flags(), den.flags()));
    }

    private Optional<PeriodValueResponse> live(PlatformAccount account, MetricDefinition definition, DateRange range) {
        // Accounts that must be reconnected (or lack a permission) have no usable authorization: don't call the API.
        if (account.getAccessMode() != AccessMode.AUTHORIZED
                || (account.getStatus() != AccountStatus.ACTIVE && account.getStatus() != AccountStatus.SYNC_FAILING)) {
            return Optional.empty();
        }
        MetricObservation observation = liveRangeTotals.fetch(account.getId(), String.valueOf(account.analyticsDataVersion()),
                account.getPlatform(), accountService.toContext(account), definition.getCode(), range.from(), range.to());
        if (observation == null || observation.value() == null) {
            return Optional.empty();
        }
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        flags.addAll(observation.flags());
        return Optional.of(new PeriodValueResponse(range.from(), range.to(), observation.value(), 1, flags));
    }

    private List<AccountMetric> dailyRows(PlatformAccount account, MetricDefinition definition, DateRange range) {
        return metricRepository.findSeries(account.getId(), List.of(definition.getId()), PeriodType.DAY,
                range.from(), range.to()).stream().filter(m -> m.getDimensionKey().isEmpty()).toList();
    }

    private static Set<QualityFlag> flagsOf(List<AccountMetric> rows) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        rows.forEach(r -> r.getQualityFlags().forEach(f -> {
            try {
                flags.add(QualityFlag.valueOf(f));
            } catch (IllegalArgumentException ignored) {
                // unknown legacy flag
            }
        }));
        return flags;
    }

    private static Set<QualityFlag> union(Set<QualityFlag> a, Set<QualityFlag> b) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        flags.addAll(a);
        flags.addAll(b);
        return flags;
    }

    private static PeriodValueResponse withFlag(PeriodValueResponse value, QualityFlag flag) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        flags.addAll(value.flags());
        flags.add(flag);
        return new PeriodValueResponse(value.from(), value.to(), value.value(), value.coverage(), flags);
    }
}
