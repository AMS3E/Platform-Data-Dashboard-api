package com.dashboard.platform.analytics.dto.request;

import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.validation.DateRangeRequest;
import com.dashboard.platform.common.validation.ValidDateRange;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

@ValidDateRange
public record ComparisonQueryRequest(
        @NotNull LocalDate from,
        @NotNull LocalDate to,
        @Size(max = 30) Set<String> metrics,
        @Size(max = 50) Set<UUID> accountIds,
        Set<PlatformCode> platforms,
        CompareMode compare) implements DateRangeRequest {
}
