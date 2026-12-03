package com.dashboard.platform.integration.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * The last day sync ranges ask for (decision #67), at the real moments of 18 November 2026. Phnom Penh is UTC+7,
 * Los Angeles UTC−8, the newest date anywhere UTC+14.
 */
class PlatformDataPolicyTest {

    static final ZoneId PT = ZoneId.of("America/Los_Angeles");

    record Policy(boolean collectsToday, boolean asksNewestDateAnywhere) implements PlatformDataPolicy {
        @Override
        public int settlingDays() {
            return 3;
        }

        @Override
        public Duration maxHistory() {
            return Duration.ofDays(730);
        }

        @Override
        public com.dashboard.platform.common.domain.PlatformCode platform() {
            return com.dashboard.platform.common.domain.PlatformCode.YOUTUBE;
        }

        @Override
        public boolean isConfigured() {
            return true;
        }
    }

    @Test
    void youTubeAsksUpToTheNewestDateAnywhereSoNoTimeZoneCutsOffADay() {
        PlatformDataPolicy youTube = new Policy(true, true);
        // Nov 18, 09:00 in Phnom Penh = Nov 17, 18:00 in Los Angeles: Nov 18 is asked for (it begins there at 15:00
        // Phnom Penh time).
        assertThat(youTube.lastRequestDay(PT, Instant.parse("2026-11-18T02:00:00Z"))).isEqualTo(LocalDate.of(2026, 11, 18));
        // Nov 18, 16:30 in Phnom Penh = Nov 18, 01:30 in Los Angeles: still Nov 18 (Nov 19 begins at UTC+14 at 10:00 UTC).
        assertThat(youTube.lastRequestDay(PT, Instant.parse("2026-11-18T09:30:00Z"))).isEqualTo(LocalDate.of(2026, 11, 18));
        // Nov 18, 18:00 in Phnom Penh: the newest date anywhere is already Nov 19.
        assertThat(youTube.lastRequestDay(PT, Instant.parse("2026-11-18T11:00:00Z"))).isEqualTo(LocalDate.of(2026, 11, 19));
    }

    @Test
    void otherPlatformsAskUpToTodayOrYesterdayInTheirReportingZone() {
        Instant now = Instant.parse("2026-11-18T02:00:00Z");
        assertThat(new Policy(true, false).lastRequestDay(PT, now)).isEqualTo(LocalDate.of(2026, 11, 17));
        assertThat(new Policy(false, false).lastRequestDay(PT, now)).isEqualTo(LocalDate.of(2026, 11, 16));
        // Asking for the newest date anywhere needs the current day.
        assertThat(new Policy(false, true).lastRequestDay(PT, now)).isEqualTo(LocalDate.of(2026, 11, 16));
    }
}
