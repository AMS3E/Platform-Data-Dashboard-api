package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.analytics.dto.Granularity;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.entity.Aggregation;
import com.dashboard.platform.metric.entity.MetricUnit;
import java.util.List;
import java.util.UUID;

public record MetricSeriesResponse(UUID accountId, String accountName, PlatformCode platform, String metricCode,
        String metricName, MetricUnit unit, Aggregation aggregation, Granularity granularity, String dimensionKey,
        String dimensionValue, List<SeriesPointResponse> points) {
}
