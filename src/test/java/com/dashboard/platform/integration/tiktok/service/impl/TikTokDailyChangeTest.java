package com.dashboard.platform.integration.tiktok.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.integration.spi.MetricObservation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The daily changes the dashboard measures between TikTok snapshots: never invented for a day without both ends. */
class TikTokDailyChangeTest {

    static final String GAUGE = "tiktok.total_likes";
    static final String FLOW = "tiktok.likes";
    static final LocalDate DAY = LocalDate.of(2026, 11, 30);

    final Map<String, String> state = new HashMap<>();

    List<MetricObservation> snapshot(LocalDate day, long value) {
        List<MetricObservation> observations = new ArrayList<>();
        Map<String, String> updates = new HashMap<>();
        TikTokIntegrationServiceImpl.measureDailyChange(GAUGE, FLOW, day, BigDecimal.valueOf(value), state,
                observations, updates);
        state.putAll(updates);
        return observations;
    }

    @Test
    void theFirstSnapshotRecordsNoChange() {
        assertThat(snapshot(DAY, 100)).isEmpty();
        assertThat(state).containsEntry("tiktok.last." + GAUGE, "2026-11-30|100");
    }

    @Test
    void theChangeIsTheNewestValueOfTheDayMinusTheNewestValueOfTheDayBefore() {
        snapshot(DAY.minusDays(1), 90);
        snapshot(DAY.minusDays(1), 100);
        assertThat(snapshot(DAY, 104)).singleElement().satisfies(o -> {
            assertThat(o.metricCode()).isEqualTo(FLOW);
            assertThat(o.periodType()).isEqualTo(PeriodType.DAY);
            assertThat(o.periodStart()).isEqualTo(DAY);
            assertThat(o.value()).isEqualByComparingTo("4");
        });
        // Later syncs on the same day keep measuring from the same base.
        assertThat(snapshot(DAY, 130)).singleElement()
                .satisfies(o -> assertThat(o.value()).isEqualByComparingTo("30"));
    }

    @Test
    void aDayWithoutASnapshotLeavesTheNextDayEmptyInsteadOfSpreadingTheChange() {
        snapshot(DAY.minusDays(3), 100);
        assertThat(snapshot(DAY, 160)).isEmpty();
        assertThat(snapshot(DAY.plusDays(1), 175)).singleElement()
                .satisfies(o -> assertThat(o.value()).isEqualByComparingTo("15"));
    }

    @Test
    void decreasesAreKeptAsTheyAre() {
        snapshot(DAY.minusDays(1), 500);
        assertThat(snapshot(DAY, 480)).singleElement()
                .satisfies(o -> assertThat(o.value()).isEqualByComparingTo("-20"));
    }

    @Test
    void aClockThatWentBackwardsStartsAgain() {
        snapshot(DAY.plusDays(2), 500);
        assertThat(snapshot(DAY, 480)).isEmpty();
        assertThat(state).containsEntry("tiktok.last." + GAUGE, "2026-11-30|480");
    }

    @Test
    void contentCursorKeepsTheRunningSumsAndMarksUnknownCounts() {
        TikTokIntegrationServiceImpl.ContentCursor start = TikTokIntegrationServiceImpl.ContentCursor.parse(null);
        assertThat(start.viewsComplete()).isTrue();
        assertThat(start.engagementsComplete()).isTrue();
        TikTokIntegrationServiceImpl.ContentCursor mid = new TikTokIntegrationServiceImpl.ContentCursor(40, 1794000000000L,
                123456, true, 7890, true);
        assertThat(TikTokIntegrationServiceImpl.ContentCursor.parse(mid.format())).isEqualTo(mid);
        TikTokIntegrationServiceImpl.ContentCursor unknown = new TikTokIntegrationServiceImpl.ContentCursor(20, 5L, 0,
                false, 0, false);
        TikTokIntegrationServiceImpl.ContentCursor parsed = TikTokIntegrationServiceImpl.ContentCursor.parse(unknown.format());
        assertThat(parsed.viewsComplete()).isFalse();
        assertThat(parsed.engagementsComplete()).isFalse();
        // A cursor saved before engagements were summed: views go on, the engagement sum is incomplete (not 0).
        TikTokIntegrationServiceImpl.ContentCursor older = TikTokIntegrationServiceImpl.ContentCursor.parse("60|42|9000");
        assertThat(older.viewSum()).isEqualTo(9000);
        assertThat(older.viewsComplete()).isTrue();
        assertThat(older.engagementsComplete()).isFalse();
    }
}
