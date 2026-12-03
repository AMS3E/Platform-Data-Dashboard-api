package com.dashboard.platform.analytics.service;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.dto.response.PeriodValueResponse;
import com.dashboard.platform.analytics.support.DateRange;
import com.dashboard.platform.metric.entity.MetricDefinition;

/**
 * Range values and period comparisons that respect each metric's aggregation rule: SUM metrics are added up,
 * LAST metrics use the latest snapshot, NON_ADDITIVE metrics are never summed, RATIO metrics are recomputed.
 */
public interface AnalyticsAggregationService {

    PeriodValueResponse rangeValue(PlatformAccount account, MetricDefinition definition, DateRange range);

    ComparisonResponse compare(PlatformAccount account, MetricDefinition definition, DateRange range, CompareMode mode);

    /**
     * {@link #compare} for several metrics of one account, in the given order. The live values they need from the
     * platform are fetched at the same time first, instead of one request after the other.
     */
    java.util.List<ComparisonResponse> compareAll(PlatformAccount account, java.util.List<MetricDefinition> definitions,
            DateRange range, CompareMode mode);
}
