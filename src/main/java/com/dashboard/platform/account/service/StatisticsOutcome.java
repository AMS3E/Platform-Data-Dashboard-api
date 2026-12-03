package com.dashboard.platform.account.service;

import com.dashboard.platform.integration.spi.AccountProfile;
import java.time.Instant;

/**
 * Result of reading an account's current statistics.
 *
 * @param error   why the read failed, or null when it succeeded
 * @param profile the account's current name, handle and avatar (null fields and a null profile change nothing)
 */
public record StatisticsOutcome(Instant at, String error, AccountProfile profile) {

    public static StatisticsOutcome success(Instant at, AccountProfile profile) {
        return new StatisticsOutcome(at, null, profile);
    }

    public static StatisticsOutcome failure(Instant at, String error) {
        return new StatisticsOutcome(at, error == null ? "The statistics could not be read." : error, null);
    }

    public boolean success() {
        return error == null;
    }
}
