package com.dashboard.platform.analytics.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;

/** Time window (ISO 8601 instants) for hourly live counters: at most eight days, kept for a week. */
public record LiveCountersQueryRequest(@NotNull Instant from, @NotNull Instant to) {

    @AssertTrue(message = "must be a window of at most eight days with from before to")
    public boolean isValidWindow() {
        return from == null || to == null || (!from.isAfter(to) && Duration.between(from, to).compareTo(Duration.ofDays(8)) <= 0);
    }
}
