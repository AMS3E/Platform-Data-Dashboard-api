package com.dashboard.platform.integration.spi;

import java.util.Set;

/**
 * A group of daily metrics a platform delivers through its own requests or reports, and so with its own availability:
 * each category knows how far the platform has published and how late it usually publishes.
 *
 * @param key          stable identifier (for example {@code channel_daily})
 * @param label        how the dashboard names it
 * @param contentLevel true for per-item metrics (stored per video or post), false for account metrics
 * @param metricCodes  catalogue codes of the daily metrics in the category; empty means every daily account metric
 */
public record DataCategory(String key, String label, boolean contentLevel, Set<String> metricCodes) {

    public DataCategory {
        metricCodes = metricCodes == null ? Set.of() : Set.copyOf(metricCodes);
    }

    /** The category of platforms that declare none: every daily account metric. */
    public static final DataCategory DAILY = new DataCategory("daily", "Daily values", false, Set.of());
}
