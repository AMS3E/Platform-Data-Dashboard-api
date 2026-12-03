package com.dashboard.platform.analytics.service;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.dto.response.DataCategoryAvailabilityResponse;
import com.dashboard.platform.integration.spi.AvailabilityCheck;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tracks, per account and data category, which reporting days were asked for, how far the platform has published and
 * how late it usually publishes. The delay is measured, never assumed: for recent days that arrived after the day
 * before them, the time between the end of the day (platform time zone) and its first arrival.
 */
public interface DataAvailabilityService {

    /** Records the categories a collection call asked for, then the stored range and observed delay of each. */
    void recordChecks(PlatformAccount account, UUID syncJobId, List<AvailabilityCheck> checks);

    /** Every data category of the account, in the platform's order (the first drives the analytics schedule). */
    List<DataCategoryAvailabilityResponse> availability(PlatformAccount account);

    /** How late the platform usually publishes the account's first category; empty while it is still being learned. */
    Optional<Duration> typicalLag(PlatformAccount account);

    /**
     * The newest day that should have arrived by {@code at} when the platform publishes a day {@code lag} after it ends
     * (platform zone): the day before the one in progress {@code lag} ago.
     */
    static LocalDate expectedDay(Instant at, Duration lag, ZoneId zone) {
        return at.minus(lag).atZone(zone).toLocalDate().minusDays(1);
    }
}
