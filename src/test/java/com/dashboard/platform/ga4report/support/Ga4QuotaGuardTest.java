package com.dashboard.platform.ga4report.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.common.exception.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Google allows 120 potentially thresholded requests per property per hour; the dashboard stops at 100. */
class Ga4QuotaGuardTest {

    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-02T03:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void thresholdedReportsAreLimitedPerPropertyAndHour() {
        MutableClock clock = new MutableClock();
        Ga4QuotaGuard guard = new Ga4QuotaGuard(clock);
        AtomicInteger calls = new AtomicInteger();
        for (int i = 0; i < Ga4QuotaGuard.THRESHOLDED_PER_HOUR; i++) {
            guard.call("468858965", 1, calls::incrementAndGet);
        }
        assertThatThrownBy(() -> guard.call("468858965", 1, calls::incrementAndGet))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    assertThat(((ApiException) e).getCode()).isEqualTo("ga4-threshold-quota");
                    assertThat(((ApiException) e).getRetryAfter()).isEqualTo(Duration.ofHours(1));
                });
        // Other properties and ordinary reports are not affected.
        guard.call("310663139", 1, calls::incrementAndGet);
        guard.call("468858965", 0, calls::incrementAndGet);
        // An hour later the budget is back.
        clock.now = clock.now.plus(Duration.ofHours(1));
        guard.call("468858965", 1, calls::incrementAndGet);
        assertThat(calls.get()).isEqualTo(Ga4QuotaGuard.THRESHOLDED_PER_HOUR + 3);
    }
}
