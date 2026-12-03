package com.dashboard.platform.analytics.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per account and data category: what the last sync asked for, how far the platform has published, how late it is. */
public interface AccountDataAvailabilityRepository {

    /** A stored row of {@code account_data_availability}. */
    record Row(String category, LocalDate lastRequestedFrom, LocalDate lastRequestedTo, UUID lastSyncJobId,
            Instant lastCheckedAt, Instant lastSuccessAt, String lastError, LocalDate earliestAvailableDate,
            LocalDate latestAvailableDate, Integer typicalLagMinutes, int lagSamples) {
    }

    /** When a reporting day of a category first arrived (the earliest first-collection time of its values). */
    record FirstArrival(LocalDate day, Instant firstCollectedAt) {
    }

    Map<String, Row> findAll(UUID accountId);

    /**
     * Records one request of a sync job for a category. Within the same job the asked-for range grows and an error
     * stays (one failed request marks the run); a new job replaces both. A success time is kept only for runs without
     * an error.
     */
    void recordCheck(UUID accountId, String category, LocalDate from, LocalDate to, UUID syncJobId, Instant at,
            String error);

    void updateDerived(UUID accountId, String category, LocalDate earliest, LocalDate latest, Integer lagMinutes,
            int lagSamples);

    /**
     * First and latest stored day of a category's daily values. Empty {@code metricCodes} means every daily account
     * metric of the account's platform.
     */
    LocalDate[] storedDays(UUID accountId, Collection<String> metricCodes, boolean content);

    /** First arrival of each stored day of a category since {@code since}, oldest day first. */
    List<FirstArrival> firstArrivals(UUID accountId, Collection<String> metricCodes, boolean content, LocalDate since);
}
