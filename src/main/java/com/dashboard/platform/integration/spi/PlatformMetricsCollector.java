package com.dashboard.platform.integration.spi;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reads metrics. Implementations must be idempotent and resumable through the cursor. */
public interface PlatformMetricsCollector extends PlatformComponent {

    /** Which catalogue metrics this account can provide right now, and why not. */
    List<MetricCapability> capabilities(AccountContext account);

    /**
     * Like {@link #capabilities(AccountContext)}, knowing the values the collector stored for the account (see
     * {@link CollectionResult#stateUpdates()}), e.g. whether a delayed report job exists and when it was created.
     */
    default List<MetricCapability> capabilities(AccountContext account, Map<String, String> state) {
        return capabilities(account);
    }

    /**
     * When the first file of a delayed report the account is waiting for is expected (YouTube: impressions, 48 hours
     * after the report job was created), from the values the collector stored; empty when nothing is awaited. The
     * engine checks more often around that moment, so the data appears soon after the platform delivers it.
     */
    default Optional<Instant> firstReportExpectedAt(Map<String, String> state) {
        return Optional.empty();
    }

    /**
     * Account-level values for the request's range. Collectors that {@link #supportsStatisticsSync() read current
     * statistics separately} return only their analytics here; the engine reads the statistics first.
     */
    CollectionResult collectAccountMetrics(CollectionRequest request);

    /**
     * Whether current statistics (counts, name, avatar) come from a separate, cheap request
     * ({@link #collectStatistics}) that can run on its own schedule, independently of the daily analytics.
     */
    default boolean supportsStatisticsSync() {
        return false;
    }

    /** Current statistics only; called when {@link #supportsStatisticsSync()} is true. */
    default StatisticsResult collectStatistics(AccountContext account) {
        throw new UnsupportedOperationException(platform() + " reads statistics together with its analytics.");
    }

    /**
     * Whether the current statistics of the account's content items (video views, likes, comments, details) come from
     * the platform's content API on their own schedule ({@link #collectContentStatistics}), apart from the analytics.
     * {@link #collectContentMetrics} then reads only analytics for the stored items
     * ({@link CollectionRequest#knownContentIds()}).
     */
    default boolean supportsContentStatisticsSync() {
        return false;
    }

    /**
     * Current statistics and details of the account's content items, without the analytics API; resumable through the
     * cursor. With {@link CollectionRequest#readContentLists()} the platform's lists are read first (new items); then
     * every known item not read yet in this run ({@link CollectionRequest#collectedContentIds()}) is refreshed, and
     * known items the platform no longer returns are reported in {@link CollectionResult#removedContentIds()}.
     */
    default CollectionResult collectContentStatistics(CollectionRequest request) {
        throw new UnsupportedOperationException(platform() + " reads its content together with its analytics.");
    }

    CollectionResult collectContentMetrics(CollectionRequest request);

    /**
     * Whether the platform delivers some daily values as report files that appear on their own schedule (YouTube
     * Reporting API: impressions and click-through rates). They are looked for on every analytics run, not only when
     * the content lists and content analytics are refreshed.
     */
    default boolean supportsReportFiles() {
        return false;
    }

    /** Reads the report files that are new since the last run; resumable through the cursor. */
    default CollectionResult collectReportFiles(CollectionRequest request) {
        return CollectionResult.empty();
    }

    /**
     * The groups of daily metrics this platform delivers through separate requests or reports, each with its own
     * availability (the first one drives how often daily analytics are checked). Collectors report what each category
     * asked for in {@link CollectionResult#availabilityChecks()}. Empty: one category with every daily account metric.
     */
    default java.util.List<DataCategory> dataCategories() {
        return java.util.List.of();
    }

    /** Audience breakdowns for one exact range, queried live. Empty when the platform provides none. */
    default Optional<AudienceReport> audience(AccountContext account, LocalDate from, LocalDate to) {
        return Optional.empty();
    }

    /**
     * Live value for one exact range, for non-additive metrics and policy-restricted totals (YouTube).
     * Empty when the platform cannot answer for that range.
     */
    default Optional<MetricObservation> queryRangeTotal(AccountContext account, String metricCode, LocalDate from,
            LocalDate to) {
        return Optional.empty();
    }
}
