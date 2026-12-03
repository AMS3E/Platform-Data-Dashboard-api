package com.dashboard.platform.integration.spi;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

/**
 * Audience breakdowns for one account and one exact range, as returned by the platform (queried live, not stored).
 * Serializable so it can be cached in Redis.
 */
public record AudienceReport(List<Breakdown> breakdowns) implements Serializable {

    public AudienceReport {
        breakdowns = breakdowns == null ? List.of() : List.copyOf(breakdowns);
    }

    /**
     * @param key         stable id, e.g. "country", "device", "age_gender"
     * @param metricLabel what the values are, e.g. "Views", "Active users", "Share of viewers"
     * @param unit        COUNT or PERCENT
     */
    public record Breakdown(String key, String title, String metricLabel, String unit, List<Row> rows)
            implements Serializable {

        public Breakdown {
            rows = rows == null ? List.of() : List.copyOf(rows);
        }
    }

    public record Row(String key, String label, BigDecimal value) implements Serializable {
    }
}
