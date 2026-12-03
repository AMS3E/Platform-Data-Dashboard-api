package com.dashboard.platform.analytics.support;

import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.Granularity;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Date arithmetic for comparisons and chart buckets.
 * <ul>
 *   <li>PREVIOUS_PERIOD: same length, ending the day before {@code from}.</li>
 *   <li>MoM / QoQ / YoY: shifted back 1 / 3 / 12 calendar months; day-of-month is clamped (31 Mar → 28/29 Feb,
 *       29 Feb → 28 Feb) and a range ending on a month's last day maps to the earlier month's last day.</li>
 * </ul>
 */
public final class ComparisonPeriods {

    private ComparisonPeriods() {
    }

    public static Optional<DateRange> previous(DateRange current, CompareMode mode) {
        if (mode == null || mode == CompareMode.NONE) {
            return Optional.empty();
        }
        return Optional.of(switch (mode) {
            case PREVIOUS_PERIOD -> {
                LocalDate to = current.from().minusDays(1);
                yield new DateRange(to.minusDays(current.days() - 1), to);
            }
            case MONTH_OVER_MONTH -> shiftMonths(current, 1);
            case QUARTER_OVER_QUARTER -> shiftMonths(current, 3);
            case YEAR_OVER_YEAR -> shiftMonths(current, 12);
            case NONE -> throw new IllegalStateException();
        });
    }

    private static DateRange shiftMonths(DateRange range, int months) {
        LocalDate from = range.from().minusMonths(months);
        LocalDate to = isLastDayOfMonth(range.to())
                ? range.to().minusMonths(months).with(TemporalAdjusters.lastDayOfMonth())
                : range.to().minusMonths(months);
        return new DateRange(from, to);
    }

    private static boolean isLastDayOfMonth(LocalDate date) {
        return date.equals(date.with(TemporalAdjusters.lastDayOfMonth()));
    }

    /** Default chart granularity: DAY up to 31 days, WEEK up to ~6 months, MONTH beyond. */
    public static Granularity defaultGranularity(DateRange range) {
        long days = range.days();
        if (days <= 31) {
            return Granularity.DAY;
        }
        return days <= 183 ? Granularity.WEEK : Granularity.MONTH;
    }

    /**
     * Consecutive buckets covering the range (ISO weeks start on Monday; quarters are Jan–Mar, Apr–Jun, Jul–Sep,
     * Oct–Dec), clipped to the range: the first and last bucket can be partial.
     */
    public static List<DateRange> buckets(DateRange range, Granularity granularity) {
        List<DateRange> buckets = new ArrayList<>();
        LocalDate cursor = range.from();
        while (!cursor.isAfter(range.to())) {
            LocalDate end = switch (granularity) {
                case DAY -> cursor;
                case WEEK -> cursor.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
                case MONTH -> cursor.with(TemporalAdjusters.lastDayOfMonth());
                case QUARTER -> cursor.withMonth((cursor.getMonthValue() - 1) / 3 * 3 + 3)
                        .with(TemporalAdjusters.lastDayOfMonth());
            };
            if (end.isAfter(range.to())) {
                end = range.to();
            }
            buckets.add(new DateRange(cursor, end));
            cursor = end.plusDays(1);
        }
        return buckets;
    }
}
