package com.dashboard.platform.analytics.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Content per publication day (days in the account's time zone; only days with published items): how many items, and
 * per metric the sum of the items' latest values up to {@code asOf} (lifetime counts) with how many items had one.
 */
public record ContentPublishedResponse(LocalDate asOf, List<Day> days) {

    public record Day(LocalDate day, long items, Map<String, ContentSummaryResponse.MetricTotal> metrics) {
    }
}
