package com.dashboard.platform.analytics.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * The content a query selects, summed up: how many items, and per metric the sum of each item's latest value up to
 * {@code asOf} (lifetime counts such as TikTok's views per video) with the number of items that had one.
 */
public record ContentSummaryResponse(long items, LocalDate asOf, Map<String, MetricTotal> metrics) {

    public record MetricTotal(BigDecimal total, long items) {
    }
}
