package com.dashboard.platform.analytics.dto.request;

import com.dashboard.platform.analytics.dto.Granularity;
import com.dashboard.platform.common.validation.DateRangeRequest;
import com.dashboard.platform.common.validation.ValidDateRange;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** Time-series query. Dates are inclusive and interpreted in each account's reporting time zone. */
@ValidDateRange
public record AnalyticsQueryRequest(
        @NotNull LocalDate from,
        @NotNull LocalDate to,
        @Size(max = 30) Set<String> metrics,
        @Size(max = 50) Set<UUID> accountIds,
        Granularity granularity) implements DateRangeRequest {
}
