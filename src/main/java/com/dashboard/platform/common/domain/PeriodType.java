package com.dashboard.platform.common.domain;

/** Bucket of a stored metric value. INSTANT is a point-in-time snapshot (period_start = period_end). */
public enum PeriodType {
    INSTANT,
    DAY,
    WEEK,
    DAYS_28,
    MONTH,
    QUARTER,
    YEAR
}
