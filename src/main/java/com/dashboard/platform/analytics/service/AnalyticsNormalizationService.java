package com.dashboard.platform.analytics.service;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.integration.spi.CollectionResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Validates collected observations against the metric catalogue, normalises them (flags, periods, units) and
 * stores them with idempotent natural-key upserts.
 */
public interface AnalyticsNormalizationService {

    NormalizationResult persist(PlatformAccount account, CollectionResult result, UUID syncJobId, int settlingDays);

    /** External ids of the account's content items stored or refreshed at or after {@code since} (one sync run). */
    Set<String> contentCollectedSince(UUID accountId, Instant since);

    /** External ids of the account's stored, not removed content items, sorted. */
    List<String> activeContentIds(UUID accountId);
}
