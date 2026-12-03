package com.dashboard.platform.analytics.service;

import java.time.LocalDate;
import java.util.List;

/** Rows written by one normalisation call plus user-safe warnings and the earliest and latest stored dates. */
public record NormalizationResult(int accountRows, int contentRows, List<String> warnings, LocalDate earliestDataDate,
        LocalDate latestDataDate) {

    public NormalizationResult(int accountRows, int contentRows, List<String> warnings, LocalDate earliestDataDate) {
        this(accountRows, contentRows, warnings, earliestDataDate, null);
    }

    public int total() {
        return accountRows + contentRows;
    }
}
