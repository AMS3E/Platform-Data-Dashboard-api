package com.dashboard.platform.synchronization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The sync log's "newest day per metric": what the platform's API really returned, per metric (decision #67). */
class NewestDayPerMetricTest {

    @Test
    void oneDayForAllMetricsIsSaidOnce() {
        Map<String, LocalDate> newest = new TreeMap<>(Map.of("youtube.views", LocalDate.of(2026, 11, 15),
                "youtube.likes", LocalDate.of(2026, 11, 15)));
        assertThat(PlatformDataCollectionServiceImpl.newestDayPerMetric(newest))
                .isEqualTo(" Newest day per metric: 2026-11-15 for all 2.");
    }

    @Test
    void differentDaysAreListedNewestFirstWithoutThePlatformPrefix() {
        Map<String, LocalDate> newest = new TreeMap<>(Map.of("youtube.views", LocalDate.of(2026, 11, 16),
                "youtube.watch_time", LocalDate.of(2026, 11, 16), "youtube.average_view_percentage",
                LocalDate.of(2026, 11, 15)));
        assertThat(PlatformDataCollectionServiceImpl.newestDayPerMetric(newest)).isEqualTo(
                " Newest day per metric: 2026-11-16: views, watch_time; 2026-11-15: average_view_percentage.");
        assertThat(PlatformDataCollectionServiceImpl.newestDayPerMetric(Map.of())).isEmpty();
    }
}
