package com.dashboard.platform.ga4report.dto.response;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The last 30 minutes of a GA4 property (Google Analytics realtime): totals (with "activeUsersLast5Minutes"), active
 * users per minute (0 = this minute) and breakdowns: countries, the chosen "active users by" dimension, audiences, up
 * to 250 pages and screens, events, key events and optionally a user property. A
 * breakdown shown as a card also has its first item's values per minute. Realtime has no traffic sources.
 */
public record Ga4RealtimeResponse(
        Instant fetchedAt,
        Map<String, BigDecimal> totals,
        List<Minute> perMinute,
        List<Breakdown> breakdowns,
        boolean thresholded) implements Serializable {

    public record Minute(int minutesAgo, BigDecimal activeUsers) implements Serializable {
    }

    /**
     * {@code topMetric}: the metric the card ranks by; {@code topPerMinute}: the values of its first item per minute
     * (empty when the card has none or the per-minute report failed).
     */
    public record Breakdown(String key, String dimension, List<String> metrics, List<Row> rows, String topMetric,
            List<MinuteValue> topPerMinute) implements Serializable {
    }

    public record Row(String value, List<BigDecimal> values) implements Serializable {
    }

    public record MinuteValue(int minutesAgo, BigDecimal value) implements Serializable {
    }
}
