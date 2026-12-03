package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.analytics.dto.DataAvailabilityState;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Availability of one data category of an account (YouTube: daily channel analytics, traffic sources, cards,
 * per-video analytics, impressions). Reporting days are platform days ({@code reportingTimezone} of the account).
 *
 * @param earliestAvailableDate first stored day
 * @param latestAvailableDate   newest stored day: the latest day the platform has published
 * @param pendingFrom           first day not published yet (null when nothing is pending or nothing is stored)
 * @param pendingTo             last day that can exist now (yesterday or today, depending on the platform)
 * @param expectedDate          newest day the platform usually has published by now, from its observed delay (null
 *                              until enough days have been observed)
 * @param lastRequestedFrom     first day the last sync asked for
 * @param lastRequestedTo       last day the last sync asked for
 * @param lastCheckedAt         when the platform was last asked (not the date of the data)
 * @param lastSuccessAt         when it last answered without an error
 * @param error                 why the last request failed (null after a success)
 * @param typicalLagHours       median hours between the end of a day and its arrival, over recent days (null while
 *                              fewer than {@code minimumLagSamples} days have been observed)
 * @param lagSamples            days the delay was measured on
 */
public record DataCategoryAvailabilityResponse(String key, String label, DataAvailabilityState state,
        LocalDate earliestAvailableDate, LocalDate latestAvailableDate, LocalDate pendingFrom, LocalDate pendingTo,
        LocalDate expectedDate, LocalDate lastRequestedFrom, LocalDate lastRequestedTo, Instant lastCheckedAt,
        Instant lastSuccessAt, String error, Double typicalLagHours, int lagSamples, int minimumLagSamples) {
}
