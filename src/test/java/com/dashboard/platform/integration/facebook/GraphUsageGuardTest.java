package com.dashboard.platform.integration.facebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.integration.facebook.client.GraphUsageGuard;
import com.dashboard.platform.integration.spi.RateLimitedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import tools.jackson.databind.json.JsonMapper;

/** Meta's usage headers pause collection for a Page (or the app) before Meta blocks it. */
class GraphUsageGuardTest {

    static final class MovableClock extends Clock {
        Instant now = Instant.parse("2026-11-18T09:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    final MovableClock clock = new MovableClock();
    final GraphUsageGuard guard = new GraphUsageGuard(JsonMapper.builder().build(), clock);

    static HttpHeaders headers(String name, String value) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(name, value);
        return headers;
    }

    @Test
    void aPageNearItsLimitPausesUntilMetasEstimateAndOnlyThatPage() {
        guard.record(headers("X-Business-Use-Case-Usage",
                "{\"111\":[{\"type\":\"pages\",\"call_count\":93,\"total_cputime\":12,\"total_time\":20,"
                        + "\"estimated_time_to_regain_access\":12}]}"), "111");
        assertThatThrownBy(() -> guard.check("111"))
                .isInstanceOfSatisfying(RateLimitedException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofMinutes(12)))
                .hasMessageContaining("resume at 2026-11-18T09:12:00Z");
        assertThatCode(() -> guard.check("222")).doesNotThrowAnyException();
        clock.now = clock.now.plus(Duration.ofMinutes(12));
        assertThatCode(() -> guard.check("111")).doesNotThrowAnyException();
    }

    @Test
    void highAppUsagePausesEveryPageForTenMinutesWhenMetaGivesNoEstimate() {
        guard.record(headers("X-App-Usage", "{\"call_count\":12,\"total_cputime\":91,\"total_time\":40}"), null);
        assertThatThrownBy(() -> guard.check("333"))
                .isInstanceOfSatisfying(RateLimitedException.class,
                        e -> assertThat(e.getRetryAfter()).isEqualTo(Duration.ofMinutes(10)));
        guard.reset();
        assertThatCode(() -> guard.check("333")).doesNotThrowAnyException();
    }

    @Test
    void usageBelowTheThresholdOrUnreadableHeadersChangeNothing() {
        guard.record(headers("X-App-Usage", "{\"call_count\":89,\"total_cputime\":10,\"total_time\":10}"), "111");
        guard.record(headers("X-Page-Usage", "not json"), "111");
        guard.record(headers("X-Business-Use-Case-Usage",
                "{\"111\":[{\"type\":\"pages\",\"call_count\":40,\"estimated_time_to_regain_access\":0}]}"), "111");
        guard.record(null, "111");
        assertThatCode(() -> guard.check("111")).doesNotThrowAnyException();
        // A Page-level usage header for the Page the request was made for.
        guard.record(headers("X-Page-Usage", "{\"call_count\":95}"), "111");
        assertThatThrownBy(() -> guard.check("111")).isInstanceOf(RateLimitedException.class);
    }
}
