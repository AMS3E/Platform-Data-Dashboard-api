package com.dashboard.platform.ga4report.dto.request;

import com.dashboard.platform.ga4report.dto.Ga4CohortGranularity;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * A cohort table: {@code count} cohorts of users by first visit, one per day, week or month, the newest one ending on
 * the report's {@code to} date, each followed for {@code count} periods.
 */
public record Ga4CohortRequest(@NotNull Ga4CohortGranularity granularity, @Min(1) @Max(12) int count) {
}
