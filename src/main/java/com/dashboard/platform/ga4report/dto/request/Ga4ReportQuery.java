package com.dashboard.platform.ga4report.dto.request;

import com.dashboard.platform.common.validation.DateRangeRequest;
import com.dashboard.platform.common.validation.ValidDateRange;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/**
 * One GA4 report: dimensions and metrics by their Data API names (checked against the property's metadata), an
 * inclusive date range in the property's time zone, an optional comparison range, filters, ordering and paging.
 * With {@code cohort}, the report is a cohort table (dimensions cohort and cohortNth…, no date range of its own).
 */
@ValidDateRange
public record Ga4ReportQuery(
        @Size(max = 9) List<String> dimensions,
        @NotEmpty @Size(max = 10) List<String> metrics,
        @NotNull LocalDate from,
        @NotNull LocalDate to,
        LocalDate compareFrom,
        LocalDate compareTo,
        @Size(max = 10) List<@Valid Ga4ReportFilter> filters,
        String orderBy,
        Boolean desc,
        @Min(1) @Max(10_000) Integer limit,
        @Min(0) @Max(100_000) Integer offset,
        @Valid Ga4CohortRequest cohort) implements DateRangeRequest {

    public List<String> dimensionsOrEmpty() {
        return dimensions == null ? List.of() : dimensions;
    }

    public List<Ga4ReportFilter> filtersOrEmpty() {
        return filters == null ? List.of() : filters;
    }

    public boolean compares() {
        return compareFrom != null && compareTo != null;
    }
}
