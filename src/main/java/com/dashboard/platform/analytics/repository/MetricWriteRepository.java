package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.integration.spi.ContentObservation;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Write-side persistence for metric history: batched natural-key upserts (INSERT … ON CONFLICT DO UPDATE), so
 * retries and overlapping sync windows never create duplicates, plus retention deletes.
 */
public interface MetricWriteRepository {

    int upsertAccountMetrics(List<MetricRow> rows, UUID syncJobId, Instant collectedAt);

    int upsertContentMetrics(List<MetricRow> rows, UUID syncJobId, Instant collectedAt);

    /** Live-counter samples (snapshot values): one per account, metric and hour, the latest of the hour kept. */
    int upsertSamples(List<MetricRow> rows, Instant sampledAt);

    int deleteSamplesBefore(Instant cutoff);

    /**
     * Inserts or updates a content item. A null type keeps the stored type (new items become VIDEO); a type the
     * observation does not confirm never replaces a confirmed one; null details keep the stored ones.
     */
    UUID upsertContentItem(UUID accountId, ContentObservation item, AccessMode accessBasis, Instant refreshedAt);

    /** Types inferred from analytics, applied to stored items whose type the platform's lists have not confirmed. */
    int updateInferredContentTypes(UUID accountId, Map<String, ContentType> types);

    /** Marks stored content items removed (the platform no longer returns them); returns how many changed. */
    int markContentRemoved(UUID accountId, Collection<String> externalContentIds, Instant at);

    /** Codes of the account's daily metrics with at least one value other than zero since {@code since}. */
    java.util.Set<String> dailyMetricsActiveSince(UUID accountId, LocalDate since);

    /** External ids of the account's stored, not removed content items, sorted. */
    List<String> activeContentIds(UUID accountId);

    /** Deletes content items removed before the cutoff; their metric history goes with them. */
    int deleteContentRemovedBefore(Instant cutoff);

    /**
     * Deletes a platform's per-content values for days before {@code before}, except each item's newest value per
     * metric. Returns deleted rows.
     */
    int deleteContentHistoryBefore(short platformId, java.time.LocalDate before);

    /** Stored, not removed content items of the account by external id (unknown ids are absent from the map). */
    Map<String, UUID> findContentItemIds(UUID accountId, Collection<String> externalContentIds);

    Optional<LocalDate> earliestAccountDataDate(UUID accountId);

    /** Latest day with a daily value for the account (none for public accounts, which only have snapshots). */
    Optional<LocalDate> latestDailyDataDate(UUID accountId);

    /** First and latest stored day of every account-level catalogue metric of the account's platform, by code. */
    Map<String, StoredDateSpan> storedDateSpans(UUID accountId);

    /** External ids of the account's content items stored or refreshed at or after {@code since}. */
    List<String> contentIdsRefreshedSince(UUID accountId, Instant since);

    int deletePublicDataCollectedBefore(short platformId, Instant cutoff);

    int deleteAccountData(UUID accountId, AccessMode onlyBasis);
}
