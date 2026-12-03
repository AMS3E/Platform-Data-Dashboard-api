package com.dashboard.platform.analytics.dto.request;

import com.dashboard.platform.common.validation.DateRangeRequest;
import com.dashboard.platform.common.validation.ValidDateRange;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/** Exact range for audience breakdowns (inclusive, in the account's reporting time zone). */
@ValidDateRange
public record AudienceQueryRequest(@NotNull LocalDate from, @NotNull LocalDate to) implements DateRangeRequest {
}
