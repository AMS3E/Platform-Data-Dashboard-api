package com.dashboard.platform.ga4report.dto.response;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.List;

/**
 * What a GA4 property offers: its settings, data streams, key events, the dimensions and metrics it can report
 * (standard and custom) and whether some reports have data at all (null when that could not be checked).
 */
public record Ga4CatalogResponse(
        String propertyId,
        String displayName,
        String timeZone,
        String currencyCode,
        LocalDate dataAvailableThrough,
        List<Stream> streams,
        List<String> keyEvents,
        List<Field> dimensions,
        List<Field> metrics,
        Availability availability,
        List<String> warnings) implements Serializable {

    /** A web or app data stream. {@code target} is the website address, Android package or iOS bundle. */
    public record Stream(String name, String type, String target) implements Serializable {
    }

    /** A dimension or metric; {@code type} only for metrics (TYPE_INTEGER, TYPE_CURRENCY, TYPE_SECONDS…). */
    public record Field(String apiName, String uiName, String description, String category, String type,
            boolean custom) implements Serializable {
    }

    /**
     * Data seen in the last 365 days: any users, ecommerce purchases or revenue, key events, and age brackets other
     * than "unknown" (demographics need Google signals and are subject to privacy thresholds).
     */
    public record Availability(Boolean users, Boolean ecommerce, Boolean keyEvents, Boolean demographics)
            implements Serializable {
    }
}
