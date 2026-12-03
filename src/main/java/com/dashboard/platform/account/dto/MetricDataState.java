package com.dashboard.platform.account.dto;

/**
 * What the dashboard can say about one metric of one account, independent of the selected period. Whether a period
 * is waiting for the platform (pending days) or had no activity follows from the period and the stored dates.
 */
public enum MetricDataState {
    /** Values are stored. */
    AVAILABLE,
    /** Nothing stored yet, and that is expected: the first sync or the platform's first report has not arrived. */
    PENDING,
    /** Synced, but the platform has not returned any value for it. */
    NO_DATA,
    /** The account's authorization does not cover it. */
    PERMISSION_REQUIRED,
    /** The platform does not provide it for this account. */
    UNSUPPORTED,
    /** The last attempt to read it failed (stored values, if any, are older). */
    FAILED
}
