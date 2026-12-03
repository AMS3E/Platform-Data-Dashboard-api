package com.dashboard.platform.account.service;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Result of reading an account's daily analytics.
 *
 * @param error          why the read failed, or null when it succeeded
 * @param latestReported newest day the platform returned in this read (null when it returned no daily values)
 * @param latestStored   newest day with stored daily values after this read
 * @param pendingFrom    first day still to come from the platform (null when nothing is pending)
 * @param pendingTo      last day asked for (the read's "today"), null when nothing is pending
 */
public record AnalyticsOutcome(Instant at, String error, LocalDate latestReported, LocalDate latestStored,
        LocalDate pendingFrom, LocalDate pendingTo) {

    public static AnalyticsOutcome failure(Instant at, String error) {
        return new AnalyticsOutcome(at, error == null ? "The daily analytics could not be read." : error, null, null,
                null, null);
    }

    public boolean success() {
        return error == null;
    }
}
