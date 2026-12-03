package com.dashboard.platform.integration.spi;

import java.time.LocalDate;

/**
 * One request of a collection run for a {@link DataCategory}: which reporting days were asked for and whether the
 * platform answered. Days asked for but not returned are not published yet; they are never stored as zero.
 *
 * @param from  first day asked for (null for report files, which are not asked for by date)
 * @param to    last day asked for, or the newest day a report file covered
 * @param error user-safe reason when the request failed, null when it succeeded
 */
public record AvailabilityCheck(String category, LocalDate from, LocalDate to, String error) {

    public static AvailabilityCheck ok(String category, LocalDate from, LocalDate to) {
        return new AvailabilityCheck(category, from, to, null);
    }

    public static AvailabilityCheck failed(String category, LocalDate from, LocalDate to, String error) {
        return new AvailabilityCheck(category, from, to, error == null ? "The request failed." : error);
    }
}
