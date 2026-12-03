package com.dashboard.platform.analytics.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.analytics.dto.DataAvailabilityState;
import com.dashboard.platform.analytics.dto.response.DataCategoryAvailabilityResponse;
import com.dashboard.platform.analytics.repository.AccountDataAvailabilityRepository.FirstArrival;
import com.dashboard.platform.analytics.repository.AccountDataAvailabilityRepository.Row;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.integration.spi.DataCategory;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The publishing delay is measured from arrivals and judged against itself; nothing is assumed. */
class DataAvailabilityServiceImplTest {

    static final ZoneId PT = ZoneId.of("America/Los_Angeles");
    static final DataCategory CHANNEL = new DataCategory("channel_daily", "Daily channel analytics", false,
            Set.of("youtube.views"));

    /** A day that arrived {@code hours} after it ended in Los Angeles. */
    static FirstArrival arrived(LocalDate day, double hours) {
        return new FirstArrival(day, day.plusDays(1).atStartOfDay(PT).toInstant()
                .plus(Duration.ofMinutes(Math.round(hours * 60))));
    }

    @Test
    void theDelayIsTheMedianOfDaysThatArrivedAfterTheDayBeforeThem() {
        LocalDate d = LocalDate.of(2026, 11, 1);
        List<FirstArrival> arrivals = List.of(arrived(d, 40), arrived(d.plusDays(1), 42), arrived(d.plusDays(2), 41),
                arrived(d.plusDays(3), 60), arrived(d.plusDays(4), 43));
        DataAvailabilityServiceImpl.Lag lag = DataAvailabilityServiceImpl.observedLag(arrivals, PT);
        // The first day has no earlier day to compare with; 42, 41, 60, 43 → median 42.5 hours.
        assertThat(lag.samples()).isEqualTo(4);
        assertThat(lag.median()).isEqualTo(Duration.ofMinutes(42 * 60 + 30));
    }

    @Test
    void daysReadTogetherByAnImportOrAfterAPauseAreNotMeasured() {
        LocalDate d = LocalDate.of(2026, 11, 1);
        Instant importTime = Instant.parse("2026-11-11T12:00:00Z");
        List<FirstArrival> arrivals = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            arrivals.add(new FirstArrival(d.plusDays(i), importTime));
        }
        // Then one day arrived on its own, and two days arrived in the same run after the stack had been stopped.
        arrivals.add(arrived(d.plusDays(10), 41));
        Instant afterPause = d.plusDays(13).atStartOfDay(PT).toInstant().plus(Duration.ofHours(70));
        arrivals.add(new FirstArrival(d.plusDays(11), afterPause));
        arrivals.add(new FirstArrival(d.plusDays(12), afterPause));
        DataAvailabilityServiceImpl.Lag lag = DataAvailabilityServiceImpl.observedLag(arrivals, PT);
        // Day 10 (41 h) counts; day 11 counts too (its day before arrived earlier); day 12 arrived with day 11.
        assertThat(lag.samples()).isEqualTo(2);
    }

    @Test
    void missingDaysAndArrivalsLongAfterTheDayAreNotMeasured() {
        LocalDate d = LocalDate.of(2026, 11, 1);
        List<FirstArrival> arrivals = List.of(arrived(d, 40), arrived(d.plusDays(2), 41), arrived(d.plusDays(3), 24 * 20));
        DataAvailabilityServiceImpl.Lag lag = DataAvailabilityServiceImpl.observedLag(arrivals, PT);
        assertThat(lag.samples()).isZero();
        assertThat(lag.median()).isNull();
    }

    static Row row(LocalDate latest, Integer lagMinutes, int samples, String error) {
        return new Row("channel_daily", latest.minusDays(7), latest, UUID.randomUUID(), Instant.now(), Instant.now(),
                error, latest.minusDays(400), latest, lagMinutes, samples);
    }

    @Test
    void eachStateFollowsTheObservedDelay() {
        // Nov 17, 02:00 UTC = Nov 16, 18:00 in Los Angeles. Runs ask up to today there (Nov 16), so Nov 16 is always
        // pending until YouTube releases it; Nov 15 ended 18 hours ago.
        Instant now = Instant.parse("2026-11-17T02:00:00Z");
        LocalDate lastPossible = LocalDate.of(2026, 11, 16);
        int lag = 42 * 60;

        // Nov 14 stored: Nov 15 and 16 are pending, but by the 42-hour delay Nov 15 is due only from Nov 18, 02:00 UTC,
        // so the dashboard has everything YouTube would have released by now.
        DataCategoryAvailabilityResponse current = DataAvailabilityServiceImpl.evaluate(CHANNEL,
                row(LocalDate.of(2026, 11, 14), lag, 10, null), null, now, PT, lastPossible);
        assertThat(current.state()).isEqualTo(DataAvailabilityState.CURRENT);
        assertThat(current.pendingFrom()).isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(current.pendingTo()).isEqualTo(lastPossible);
        assertThat(current.expectedDate()).isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(current.typicalLagHours()).isEqualTo(42.0);

        // Nov 13 stored: Nov 14 is due but still within the tolerance (half the delay, at least 12 hours): waiting.
        assertThat(DataAvailabilityServiceImpl.evaluate(CHANNEL, row(LocalDate.of(2026, 11, 13), lag, 10, null), null,
                now, PT, lastPossible).state()).isEqualTo(DataAvailabilityState.WAITING);

        // Today stored (a platform with partial values for the current day): nothing pending.
        DataCategoryAvailabilityResponse complete = DataAvailabilityServiceImpl.evaluate(CHANNEL,
                row(lastPossible, lag, 10, null), null, now, PT, lastPossible);
        assertThat(complete.state()).isEqualTo(DataAvailabilityState.CURRENT);
        assertThat(complete.pendingFrom()).isNull();

        // Only Nov 10 stored: Nov 11 should have arrived long ago.
        assertThat(DataAvailabilityServiceImpl.evaluate(CHANNEL, row(LocalDate.of(2026, 11, 10), lag, 10, null), null,
                now, PT, lastPossible).state()).isEqualTo(DataAvailabilityState.DELAYED);

        // The same while the delay is still being learned: waiting, never delayed.
        DataCategoryAvailabilityResponse learning = DataAvailabilityServiceImpl.evaluate(CHANNEL,
                row(LocalDate.of(2026, 11, 10), null, 1, null), null, now, PT, lastPossible);
        assertThat(learning.state()).isEqualTo(DataAvailabilityState.WAITING);
        assertThat(learning.expectedDate()).isNull();
        // While learning, only the current day missing (yesterday stored) is current; no delay is assumed.
        DataCategoryAvailabilityResponse learningCurrent = DataAvailabilityServiceImpl.evaluate(CHANNEL,
                row(LocalDate.of(2026, 11, 15), null, 1, null), null, now, PT, lastPossible);
        assertThat(learningCurrent.state()).isEqualTo(DataAvailabilityState.CURRENT);
        assertThat(learningCurrent.pendingFrom()).isEqualTo(lastPossible);

        // A failed request, and an analytics failure the account reports for its first category.
        assertThat(DataAvailabilityServiceImpl.evaluate(CHANNEL, row(lastPossible, lag, 10, "HTTP 500"), null, now, PT,
                lastPossible).state()).isEqualTo(DataAvailabilityState.FAILED);
        assertThat(DataAvailabilityServiceImpl.evaluate(CHANNEL, row(lastPossible, lag, 10, null), "HTTP 500", now, PT,
                lastPossible).error()).isEqualTo("HTTP 500");
        assertThat(DataAvailabilityServiceImpl.evaluate(CHANNEL, null, null, now, PT, lastPossible).state())
                .isEqualTo(DataAvailabilityState.NOT_CHECKED);
    }

    @Test
    void aDayIsExpectedOnceTheDelayHasPassedSinceItEnded() {
        // Nov 15 ends at Nov 16 00:00 PT = 08:00 UTC; with a 42-hour delay it is expected from Nov 18, 02:00 UTC.
        Duration lag = Duration.ofHours(42);
        assertThat(DataAvailabilityService.expectedDay(Instant.parse("2026-11-18T01:59:00Z"), lag, PT))
                .isEqualTo(LocalDate.of(2026, 11, 14));
        assertThat(DataAvailabilityService.expectedDay(Instant.parse("2026-11-18T02:00:00Z"), lag, PT))
                .isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(DataAvailabilityServiceImpl.tolerance(Duration.ofHours(10))).isEqualTo(Duration.ofHours(12));
        assertThat(DataAvailabilityServiceImpl.tolerance(lag)).isEqualTo(Duration.ofHours(21));
    }
}
