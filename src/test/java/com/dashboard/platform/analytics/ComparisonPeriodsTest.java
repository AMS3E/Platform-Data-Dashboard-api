package com.dashboard.platform.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.Granularity;
import com.dashboard.platform.analytics.support.ComparisonPeriods;
import com.dashboard.platform.analytics.support.DateRange;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComparisonPeriodsTest {

    private static DateRange range(String from, String to) {
        return new DateRange(LocalDate.parse(from), LocalDate.parse(to));
    }

    @Test
    void previousPeriodHasTheSameLengthAndEndsTheDayBefore() {
        DateRange previous = ComparisonPeriods.previous(range("2026-11-06", "2026-11-12"), CompareMode.PREVIOUS_PERIOD)
                .orElseThrow();
        assertThat(previous).isEqualTo(range("2026-10-30", "2026-11-05"));
        assertThat(previous.days()).isEqualTo(7);
    }

    @Test
    void monthOverMonthMapsFullMonthsAndClampsDays() {
        assertThat(ComparisonPeriods.previous(range("2026-03-01", "2026-03-31"), CompareMode.MONTH_OVER_MONTH))
                .contains(range("2026-02-01", "2026-02-28"));
        assertThat(ComparisonPeriods.previous(range("2028-03-31", "2028-03-31"), CompareMode.MONTH_OVER_MONTH))
                .contains(range("2028-02-29", "2028-02-29"));
        assertThat(ComparisonPeriods.previous(range("2026-02-01", "2026-02-28"), CompareMode.MONTH_OVER_MONTH))
                .contains(range("2026-01-01", "2026-01-31"));
    }

    @Test
    void quarterAndYearOverYear() {
        assertThat(ComparisonPeriods.previous(range("2026-07-01", "2026-09-30"), CompareMode.QUARTER_OVER_QUARTER))
                .contains(range("2026-04-01", "2026-06-30"));
        assertThat(ComparisonPeriods.previous(range("2028-02-29", "2028-02-29"), CompareMode.YEAR_OVER_YEAR))
                .contains(range("2027-02-28", "2027-02-28"));
        assertThat(ComparisonPeriods.previous(range("2026-01-01", "2026-12-31"), CompareMode.NONE)).isEmpty();
    }

    @Test
    void bucketsAreClippedToTheRangeAndWeeksStartOnMonday() {
        List<DateRange> weeks = ComparisonPeriods.buckets(range("2026-11-04", "2026-11-18"), Granularity.WEEK);
        assertThat(weeks).containsExactly(range("2026-11-04", "2026-11-08"), range("2026-11-09", "2026-11-15"),
                range("2026-11-16", "2026-11-18"));
        List<DateRange> months = ComparisonPeriods.buckets(range("2026-01-15", "2026-03-10"), Granularity.MONTH);
        assertThat(months).containsExactly(range("2026-01-15", "2026-01-31"), range("2026-02-01", "2026-02-28"),
                range("2026-03-01", "2026-03-10"));
        assertThat(ComparisonPeriods.buckets(range("2026-11-01", "2026-11-03"), Granularity.DAY)).hasSize(3);
    }

    @Test
    void quartersAreCalendarQuartersClippedToTheRange() {
        assertThat(ComparisonPeriods.buckets(range("2025-11-20", "2026-08-05"), Granularity.QUARTER)).containsExactly(
                range("2025-11-20", "2025-12-31"), range("2026-01-01", "2026-03-31"), range("2026-04-01", "2026-06-30"),
                range("2026-07-01", "2026-08-05"));
        assertThat(ComparisonPeriods.buckets(range("2026-10-01", "2026-12-31"), Granularity.QUARTER))
                .containsExactly(range("2026-10-01", "2026-12-31"));
        // Twenty years of days stay one bucket per day.
        assertThat(ComparisonPeriods.buckets(range("2006-01-01", "2025-12-31"), Granularity.DAY)).hasSize(7305);
    }

    @Test
    void defaultGranularityDependsOnRangeLength() {
        assertThat(ComparisonPeriods.defaultGranularity(range("2026-10-14", "2026-11-12"))).isEqualTo(Granularity.DAY);
        assertThat(ComparisonPeriods.defaultGranularity(range("2026-06-01", "2026-11-12"))).isEqualTo(Granularity.WEEK);
        assertThat(ComparisonPeriods.defaultGranularity(range("2025-11-13", "2026-11-12"))).isEqualTo(Granularity.MONTH);
    }
}
