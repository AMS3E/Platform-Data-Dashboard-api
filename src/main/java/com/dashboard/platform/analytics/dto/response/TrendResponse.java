package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.analytics.dto.Granularity;
import java.time.LocalDate;
import java.util.List;

public record TrendResponse(LocalDate from, LocalDate to, Granularity granularity, List<MetricSeriesResponse> series,
        List<ChartAnnotationResponse> annotations) {
}
