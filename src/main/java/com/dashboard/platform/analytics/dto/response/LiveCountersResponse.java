package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.entity.MetricUnit;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Live counters (subscribers, followers, lifetime views, video counts) as the platform reported them at each hourly
 * sync. Values are shown as recorded; nothing is calculated from them.
 */
public record LiveCountersResponse(UUID accountId, PlatformCode platform, Instant from, Instant to,
        List<Series> series) {

    public record Series(String metricCode, String metricName, MetricUnit unit, List<Point> points) {
    }

    public record Point(Instant at, BigDecimal value) {
    }
}
