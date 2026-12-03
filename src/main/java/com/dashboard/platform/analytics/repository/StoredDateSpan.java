package com.dashboard.platform.analytics.repository;

import java.time.LocalDate;

/**
 * First and latest stored day of one account metric: daily values when the metric has them, otherwise recorded counts
 * (snapshots) or any other stored period. Both are null when nothing is stored.
 */
public record StoredDateSpan(LocalDate first, LocalDate latest) {

    public static final StoredDateSpan NONE = new StoredDateSpan(null, null);
}
