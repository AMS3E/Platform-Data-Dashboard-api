package com.dashboard.platform.integration.spi;

import java.time.Duration;
import java.util.Optional;

/** Platform data rules enforced by the sync and purge jobs. */
public interface PlatformDataPolicy extends PlatformComponent {

    /** Maximum storage time for data collected without authorization (YouTube: 30 days). */
    default Optional<Duration> publicDataRetention() {
        return Optional.empty();
    }

    /**
     * How long daily per-content values are kept (TikTok: 90 days, decision #93). Older values are deleted, except each
     * item's newest value per metric, so the content list still shows every item's latest counts. Empty: kept as long
     * as the item.
     */
    default Optional<Duration> contentHistoryRetention() {
        return Optional.empty();
    }

    /** Maximum interval between authorization re-checks (YouTube: at most 30 days; we use 25). */
    default Optional<Duration> authorizationRecheck() {
        return Optional.empty();
    }

    /** Whether values computed by this dashboard (change %, rates) may be shown. */
    default boolean derivedMetricsAllowed() {
        return true;
    }

    default PurgeRule onDisconnect() {
        return PurgeRule.KEEP;
    }

    /**
     * Whether sync ranges end today (in the account's reporting zone) instead of yesterday. Values a platform returns
     * for the current day are partial (flagged provisional) and are completed by later runs; a day it has not
     * released yet is simply absent and stays pending. Only platforms that reject the current day in a request ask up
     * to yesterday. How late a platform releases is not configured: it is measured from when each day first arrived
     * (see the data availability service).
     */
    default boolean collectsToday() {
        return true;
    }

    /**
     * Whether sync ranges end on the newest calendar date anywhere on Earth (UTC+14) instead of today in the reporting
     * zone, so no time zone, the server's or the viewer's, cuts a day off: on Nov 18, 09:00 in Phnom Penh (still
     * Nov 17 in Los Angeles) a run asks up to Nov 18. The platform returns nothing for a day it has not released or not
     * started; such days stay pending. Only meaningful with {@link #collectsToday()}.
     */
    default boolean asksNewestDateAnywhere() {
        return false;
    }

    /** The zone whose calendar date is the newest anywhere (Line Islands, UTC+14). */
    java.time.ZoneOffset NEWEST_DATE_ZONE = java.time.ZoneOffset.ofHours(14);

    /**
     * The last day sync ranges cover now for an account whose reporting days follow {@code zone}: yesterday for
     * platforms that reject the current day, the newest date anywhere for platforms that ask for it, else today.
     */
    default java.time.LocalDate lastRequestDay(java.time.ZoneId zone, java.time.Instant now) {
        java.time.LocalDate today = java.time.LocalDate.ofInstant(now, zone);
        if (!collectsToday()) {
            return today.minusDays(1);
        }
        if (!asksNewestDateAnywhere()) {
            return today;
        }
        java.time.LocalDate newest = java.time.LocalDate.ofInstant(now, NEWEST_DATE_ZONE);
        return newest.isAfter(today) ? newest : today;
    }

    /**
     * Whether the platform restates older daily values after {@link #settlingDays()} and the incremental runs'
     * revision window, so they are read again every {@code pdd.sync.history-refresh-interval} (history refresh job).
     */
    default boolean revisesHistory() {
        return false;
    }

    /** Recent days re-fetched on every incremental run because the platform still revises them. */
    int settlingDays();

    /** How far back the platform can return historical data. */
    Duration maxHistory();

    /**
     * Whether the first sync of an authorized account reaches back the whole {@link #maxHistory()} (the collector
     * skips what predates the account) instead of stopping at {@code pdd.sync.default-backfill-days}.
     */
    default boolean backfillFullHistory() {
        return false;
    }

    /**
     * Raised when the collector starts reading history it did not read before. Authorized accounts last
     * backfilled with a lower version get one more backfill on their next sync. Accounts without a recorded
     * version count as version 1.
     */
    default int backfillVersion() {
        return 1;
    }
}
