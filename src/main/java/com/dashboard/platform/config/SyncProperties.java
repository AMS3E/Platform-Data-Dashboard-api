package com.dashboard.platform.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Synchronisation engine settings (pdd.sync.*).
 *
 * @param accountMetricsInterval  full syncs of platforms that read current statistics together with their analytics
 * @param statisticsInterval      current-statistics refreshes of platforms that read them separately (YouTube)
 * @param analyticsInterval       full syncs (daily analytics, content) of platforms with a separate statistics refresh
 * @param pendingRetryInterval    the same, while the newest stored day is older than the platform usually publishes
 * @param firstReportRetryInterval the same, from a day before to a day after a delayed report's first file is due
 *                                 (YouTube impressions), so it appears soon after the platform delivers it
 * @param analyticsRevisionDays   recent days read again by every incremental run, because platforms revise them
 * @param maxPendingDays          longest gap of unpublished days an incremental run asks for again (longer gaps need a
 *                                backfill)
 * @param statisticsMinAge        statistics younger than this are not refreshed when the dashboard opens
 * @param contentStatisticsInterval refreshes of the current statistics of the account's content (video views, likes,
 *                                comments) for platforms that read them separately (YouTube Data API)
 * @param contentListInterval     how often such a refresh also reads the platform's content lists (new videos);
 *                                the other refreshes read the stored videos only
 * @param historyRefreshInterval  how often older daily analytics are read again (platforms that revise them: YouTube)
 * @param historyRefreshDays      how many days, up to today, such a history refresh reads again
 */
@ConfigurationProperties(prefix = "pdd.sync")
public record SyncProperties(boolean enabled, String workerId, Duration workerPollInterval,
        Duration plannerInterval, int batchSize, Duration leaseDuration, int maxAttempts, Duration baseBackoff,
        Duration maxBackoff, Duration accountMetricsInterval, Duration contentRefreshInterval, int defaultBackfillDays,
        int pageBudget, int maxPagesPerRun, Duration syncLogRetention, Duration auditRetention,
        Duration statisticsInterval, Duration analyticsInterval, Duration pendingRetryInterval,
        int analyticsRevisionDays, int maxPendingDays, Duration statisticsMinAge, Duration contentStatisticsInterval,
        Duration contentListInterval, Duration firstReportRetryInterval, Duration historyRefreshInterval,
        int historyRefreshDays) {

    public SyncProperties {
        if (workerId == null || workerId.isBlank()) {
            workerId = "worker-" + ProcessHandle.current().pid();
        }
        workerPollInterval = workerPollInterval == null ? Duration.ofSeconds(10) : workerPollInterval;
        plannerInterval = plannerInterval == null ? Duration.ofMinutes(5) : plannerInterval;
        batchSize = batchSize <= 0 ? 4 : batchSize;
        leaseDuration = leaseDuration == null ? Duration.ofMinutes(15) : leaseDuration;
        maxAttempts = maxAttempts <= 0 ? 5 : maxAttempts;
        baseBackoff = baseBackoff == null ? Duration.ofSeconds(30) : baseBackoff;
        maxBackoff = maxBackoff == null ? Duration.ofMinutes(30) : maxBackoff;
        accountMetricsInterval = accountMetricsInterval == null ? Duration.ofHours(1) : accountMetricsInterval;
        contentRefreshInterval = contentRefreshInterval == null ? Duration.ofHours(6) : contentRefreshInterval;
        defaultBackfillDays = defaultBackfillDays <= 0 ? 730 : defaultBackfillDays;
        pageBudget = pageBudget <= 0 ? 10 : pageBudget;
        maxPagesPerRun = maxPagesPerRun <= 0 ? 50 : maxPagesPerRun;
        syncLogRetention = syncLogRetention == null ? Duration.ofDays(90) : syncLogRetention;
        auditRetention = auditRetention == null ? Duration.ofDays(365) : auditRetention;
        statisticsInterval = statisticsInterval == null ? Duration.ofMinutes(30) : statisticsInterval;
        analyticsInterval = analyticsInterval == null ? Duration.ofHours(6) : analyticsInterval;
        pendingRetryInterval = pendingRetryInterval == null ? Duration.ofHours(1) : pendingRetryInterval;
        analyticsRevisionDays = analyticsRevisionDays <= 0 ? 7 : analyticsRevisionDays;
        maxPendingDays = maxPendingDays <= 0 ? 400 : maxPendingDays;
        statisticsMinAge = statisticsMinAge == null ? Duration.ofMinutes(15) : statisticsMinAge;
        contentStatisticsInterval = contentStatisticsInterval == null ? Duration.ofHours(2) : contentStatisticsInterval;
        contentListInterval = contentListInterval == null ? Duration.ofHours(6) : contentListInterval;
        firstReportRetryInterval = firstReportRetryInterval == null ? Duration.ofMinutes(15) : firstReportRetryInterval;
        historyRefreshInterval = historyRefreshInterval == null ? Duration.ofDays(30) : historyRefreshInterval;
        historyRefreshDays = historyRefreshDays <= 0 ? 400 : historyRefreshDays;
    }
}
