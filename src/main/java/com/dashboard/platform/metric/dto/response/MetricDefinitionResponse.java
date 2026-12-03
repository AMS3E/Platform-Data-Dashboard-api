package com.dashboard.platform.metric.dto.response;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.entity.Aggregation;
import com.dashboard.platform.metric.entity.MetricCategory;
import com.dashboard.platform.metric.entity.MetricKind;
import com.dashboard.platform.metric.entity.MetricScope;
import com.dashboard.platform.metric.entity.MetricUnit;
import java.time.LocalDate;
import java.util.Set;

public record MetricDefinitionResponse(String code, PlatformCode platform, String displayName, String description,
        MetricCategory category, MetricScope scope, MetricKind kind, Aggregation aggregation, MetricUnit unit,
        Set<PeriodType> supportedPeriods, AccessMode accessRequirement, boolean derived, boolean headline,
        String dimensionKey, LocalDate deprecatedOn, String notes) {
}
