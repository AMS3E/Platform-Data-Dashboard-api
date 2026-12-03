package com.dashboard.platform.ga4report.dto;

/** How a GA4 report filter matches a dimension value (case-insensitive). */
public enum Ga4FilterOperator {
    EXACT,
    CONTAINS,
    BEGINS_WITH,
    IN_LIST
}
