package com.dashboard.platform.analytics.support;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Inclusive date range. */
public record DateRange(LocalDate from, LocalDate to) {

    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && !date.isAfter(to);
    }
}
