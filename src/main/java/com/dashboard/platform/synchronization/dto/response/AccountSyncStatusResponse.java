package com.dashboard.platform.synchronization.dto.response;

import com.dashboard.platform.analytics.dto.response.DataCategoryAvailabilityResponse;
import com.dashboard.platform.synchronization.dto.SyncState;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Freshness of one account's data. Current statistics and daily analytics are reported separately: the time of a
 * sync never says how far the platform has published its daily values.
 *
 * @param lastSuccessfulSyncAt  last successful sync of any kind (a statistics refresh included)
 * @param lastAttemptAt         when the last full sync finished, successfully or not
 * @param latestReportingDate   newest day with stored daily values (null without daily data)
 * @param expectedReportingDate newest day the platform usually has published by now, from the delay observed for
 *                              this account (null without daily data and while the delay is still being learned)
 * @param nextScheduledSyncAt   when the next automatic sync of any kind is due (null while one is running)
 * @param lastWarning           message of the last sync when it finished with warnings
 * @param statistics            current statistics: counts such as subscribers, lifetime views and videos
 * @param analytics             daily analytics; null for accounts without daily data (public tracking)
 * @param contentStatistics     current statistics of the account's content (video views, likes, comments, details),
 *                              for platforms that read them on their own schedule (YouTube); null otherwise
 * @param categories            availability of each data category (YouTube: daily channel analytics, traffic sources,
 *                              cards, per-video analytics, impressions), each with its own newest day, pending days and
 *                              observed delay; empty for accounts without daily data
 */
public record AccountSyncStatusResponse(SyncState state, String reason, Instant lastSuccessfulSyncAt, Instant lastAttemptAt,
        LocalDate latestReportingDate, LocalDate expectedReportingDate, Instant nextScheduledSyncAt, ActiveJob activeJob,
        String lastWarning, StatisticsSync statistics, AnalyticsSync analytics, StatisticsSync contentStatistics,
        java.util.List<DataCategoryAvailabilityResponse> categories) {

    /**
     * The queued or running job, with its progress so far.
     *
     * @param nextAttemptAt when a queued job runs (again)
     * @param waitingFor    why a queued job waits past now: {@code RATE_LIMITED} (the platform's rate limit, for
     *                      Facebook also Meta's usage reaching 90 %) or {@code QUOTA_EXHAUSTED}; null otherwise
     */
    public record ActiveJob(UUID id, SyncJobType jobType, SyncStatus status, Instant startedAt, int recordsWritten,
            int apiCalls, Instant nextAttemptAt, String waitingFor) {
    }

    /**
     * Current statistics.
     *
     * @param lastRetrievedAt when they were last retrieved successfully
     * @param lastAttemptAt   when they were last asked for
     * @param error           why the last attempt failed (null after a success)
     * @param separate        whether they are refreshed on their own schedule (YouTube) rather than with every sync
     * @param nextSyncAt      when the next refresh is due (null while a job is running)
     */
    public record StatisticsSync(Instant lastRetrievedAt, Instant lastAttemptAt, String error, boolean separate,
            Instant nextSyncAt) {
    }

    /**
     * Daily analytics. The pending range is computed for the moment of the request in the platform's reporting time
     * zone: every day after the newest stored one, up to today. Those days are asked for again by every analytics run
     * until the platform publishes them; they are never stored as zero.
     *
     * @param lastCheckedAt       when the platform was last asked successfully (not the date of the data)
     * @param latestAvailableDate newest day the platform returned in that read
     * @param latestStoredDate    newest day with stored daily values
     * @param pendingFrom         first day not published yet (null when nothing is pending)
     * @param pendingTo           the last day runs ask for (YouTube: the newest date anywhere; null when nothing is
     *                            pending)
     * @param pendingDays         each pending day with its state on the platform's clock, oldest first (at most the
     *                            newest {@code 31}; {@code pendingFrom} says where a longer gap starts)
     * @param expectedDate        newest day the platform usually has published by now (observed delay; null while
     *                            it is still being learned)
     * @param reportingTimezone   the platform's day boundaries (YouTube: America/Los_Angeles)
     * @param error               why the last read failed (null after a success)
     * @param nextSyncAt          when the next read is due (null while a job is running)
     */
    public record AnalyticsSync(Instant lastCheckedAt, LocalDate latestAvailableDate, LocalDate latestStoredDate,
            LocalDate pendingFrom, LocalDate pendingTo, java.util.List<PendingDay> pendingDays, LocalDate expectedDate,
            String reportingTimezone, String error, Instant nextSyncAt) {
    }

    /**
     * A day asked for but not returned yet. {@code NOT_RELEASED}: the day is over on the platform's clock and its
     * numbers are not released yet; {@code IN_PROGRESS}: the day is still running there; {@code NOT_STARTED}: it has not
     * begun there yet (YouTube's Nov 18 begins at 15:00 in Phnom Penh). {@code startsAt}/{@code endsAt}: the day's
     * boundaries on the platform's clock.
     */
    public record PendingDay(LocalDate date, com.dashboard.platform.synchronization.dto.PendingDayState state,
            Instant startsAt, Instant endsAt) {
    }
}
