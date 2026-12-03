package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.account.dto.MetricDataState;
import java.time.LocalDate;

/**
 * One catalogue metric for one account: whether it can be provided, its data state and how far it is stored.
 *
 * @param available  whether the account can provide it (now or once a first report arrives)
 * @param reason     why it is not available, pending, without data or failed (null when available)
 * @param state      the metric's data state
 * @param firstDate  first stored day (daily values, else recorded counts); null when nothing is stored and for
 *                   content metrics
 * @param latestDate latest stored day, for daily metrics the newest the platform has published; null as above
 * @param expectedBy when the platform's first report is expected (pending report-file metrics), when known
 * @param expectedAt the same as a moment, when the platform documents it (YouTube: 48 hours after the report job)
 * @param inactive   a daily metric with stored values but none other than zero in the last
 *                   {@value com.dashboard.platform.account.service.MetricAvailabilityService#INACTIVE_AFTER_DAYS} days
 *                   (for example cards on a channel that does not use them); the dashboard leaves it out of its lists
 */
public record MetricCapabilityResponse(String metricCode, boolean available, String reason, MetricDataState state,
        LocalDate firstDate, LocalDate latestDate, LocalDate expectedBy, java.time.Instant expectedAt,
        boolean inactive) {
}
