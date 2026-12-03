package com.dashboard.platform.metric.entity;

/**
 * How values may be combined over a date range.
 * SUM: daily values may be added. LAST: latest snapshot. NON_ADDITIVE: unique counts and averages, never summed,
 * only taken from the platform for the exact period. RATIO: recomputed from numerator and denominator.
 */
public enum Aggregation {
    SUM,
    LAST,
    NON_ADDITIVE,
    RATIO
}
