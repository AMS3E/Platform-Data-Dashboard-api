package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.entity.MetricUnit;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Current vs comparison period. Change values are null when they would mislead (missing or partial data) or
 * when platform policy forbids derived values; {@code changeSuppressedReason} explains why.
 */
public record ComparisonResponse(UUID accountId, String accountName, String metricCode, String metricName,
        PlatformCode platform, MetricUnit unit, CompareMode mode, PeriodValueResponse current,
        PeriodValueResponse previous, BigDecimal absoluteChange, BigDecimal percentChange,
        String changeSuppressedReason) {
}
