package com.dashboard.platform.account.service;

import com.dashboard.platform.account.entity.AccountStatus;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Result of a sync run applied to an account.
 *
 * @param newStatus            status to set, or null to keep the current one
 * @param earliestDataDate     earliest date with stored data after the run, used for "data available from"
 * @param latestDataDate       latest day with daily values after the run, used for "data available through"
 */
public record SyncOutcome(boolean success, Instant at, AccountStatus newStatus, String statusReason,
        LocalDate earliestDataDate, LocalDate latestDataDate) {

    public SyncOutcome(boolean success, Instant at, AccountStatus newStatus, String statusReason,
            LocalDate earliestDataDate) {
        this(success, at, newStatus, statusReason, earliestDataDate, null);
    }
}
