package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * A row to upsert into account_metrics (subjectId = account id) or content_metrics (subjectId = content item id;
 * dimensions ignored).
 */
public record MetricRow(UUID subjectId, int metricDefinitionId, PeriodType periodType, LocalDate periodStart,
        LocalDate periodEnd, String dimensionKey, String dimensionValue, BigDecimal value, AccessMode accessBasis,
        Set<String> qualityFlags) {
}
