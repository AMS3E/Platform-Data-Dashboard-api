package com.dashboard.platform.synchronization.support;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.synchronization.repository.AccountSyncStateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * When an account's scheduled syncs are due. Platforms that read current statistics separately (YouTube) get a
 * statistics refresh every {@code statistics-interval} and a full sync (daily analytics, content) every
 * {@code analytics-interval}, or every {@code pending-retry-interval} while a new day is due by the delay observed for
 * the account (or while that delay is still being learned), and every {@code first-report-retry-interval} from a day
 * before to a day after a delayed report's first file is due (YouTube impressions). Other platforms get a full sync
 * every {@code account-metrics-interval}.
 */
@Component
@RequiredArgsConstructor
public class SyncSchedule {

    private final PlatformIntegrationRegistry registry;
    private final DataAvailabilityService availability;
    private final SyncProperties properties;
    private final AccountSyncStateRepository syncState;
    private final Clock clock;

    /** Whether the account's current statistics are refreshed on their own schedule. */
    public boolean separateStatistics(PlatformAccount account) {
        return registry.isImplemented(account.getPlatform())
                && registry.collector(account.getPlatform()).supportsStatisticsSync();
    }

    /**
     * True while daily analytics should be checked often ({@code pending-retry-interval}): nothing is stored yet, or a
     * day is pending and either the platform's delay is still being learned or the next day is due (by the delay
     * observed for this account) within {@link #DUE_MARGIN}. No delay is assumed.
     */
    public boolean awaitingNewDays(PlatformAccount account) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED) {
            return false;
        }
        LocalDate latest = account.getDataAvailableThrough();
        if (latest == null) {
            return true;
        }
        if (!latest.isBefore(lastPossibleDay(account))) {
            return false;
        }
        Optional<Duration> lag = availability.typicalLag(account);
        if (lag.isEmpty()) {
            return true;
        }
        Duration margin = lag.get().dividedBy(4).compareTo(DUE_MARGIN) < 0 ? lag.get().dividedBy(4) : DUE_MARGIN;
        return latest.isBefore(DataAvailabilityService.expectedDay(clock.instant().plus(margin), lag.get(),
                account.zoneId()));
    }

    /**
     * True from {@link #FIRST_REPORT_WINDOW} before to {@link #FIRST_REPORT_WINDOW} after the moment the platform's
     * first file of a delayed report is due (YouTube impressions: 48 hours after the report job was created), until it
     * has been read.
     */
    public boolean awaitingFirstReport(PlatformAccount account) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED || !registry.isImplemented(account.getPlatform())) {
            return false;
        }
        Optional<Instant> due = registry.collector(account.getPlatform()).firstReportExpectedAt(syncState.findAll(account.getId()));
        if (due.isEmpty()) {
            return false;
        }
        Instant now = clock.instant();
        return !now.isBefore(due.get().minus(FIRST_REPORT_WINDOW)) && !now.isAfter(due.get().plus(FIRST_REPORT_WINDOW));
    }

    /** Frequent checks for a first report file run this long before and after it is due. */
    static final Duration FIRST_REPORT_WINDOW = Duration.ofHours(24);

    /** Hourly checks start this long (at most a quarter of the delay) before the next day is due. */
    static final Duration DUE_MARGIN = Duration.ofHours(6);

    /** The last day sync ranges ask for now (see {@code PlatformDataPolicy#lastRequestDay}). */
    public LocalDate lastPossibleDay(PlatformAccount account) {
        return registry.dataPolicy(account.getPlatform()).lastRequestDay(account.zoneId(), clock.instant());
    }

    /** Time between full syncs for this account right now. */
    public Duration fullSyncInterval(PlatformAccount account) {
        if (!separateStatistics(account)) {
            return properties.accountMetricsInterval();
        }
        Duration analytics = properties.analyticsInterval();
        if (awaitingFirstReport(account) && properties.firstReportRetryInterval().compareTo(analytics) < 0) {
            return properties.firstReportRetryInterval();
        }
        if (awaitingNewDays(account) && properties.pendingRetryInterval().compareTo(analytics) < 0) {
            return properties.pendingRetryInterval();
        }
        return analytics;
    }

    /** When the next full sync is due; null before the first one. */
    public Instant nextFullSync(PlatformAccount account) {
        Instant last = account.getLastSyncAt();
        if (last == null) {
            return null;
        }
        if (todaysTotalsMissing(account)) {
            Instant now = clock.instant();
            return now.isBefore(last) ? last : now;
        }
        return last.plus(fullSyncInterval(account));
    }

    /**
     * True for an account of a platform without history (TikTok: today's totals can only be read today, and a day
     * without a save stays empty) whose last full sync succeeded, but whose totals were last read on an earlier day of
     * the account's zone. Either a new day has begun, or the last job resumed one of an earlier day after its account
     * step had already run (the machine was off overnight, 2026-12-01). The next full sync is then due at once, so
     * every day gets its saved totals as early as possible. A failed last sync keeps the usual interval.
     */
    boolean todaysTotalsMissing(PlatformAccount account) {
        Instant last = account.getLastSyncAt();
        Instant succeeded = account.getLastSuccessfulSyncAt();
        Instant read = account.getStatisticsSyncedAt();
        if (last == null || succeeded == null || read == null || succeeded.isBefore(last)
                || !registry.isImplemented(account.getPlatform()) || separateStatistics(account)
                || registry.dataPolicy(account.getPlatform()).maxHistory().compareTo(Duration.ofDays(1)) > 0) {
            return false;
        }
        return LocalDate.ofInstant(read, account.zoneId()).isBefore(today(account));
    }

    /** When the next statistics refresh is due (the next full sync for platforms without a separate refresh). */
    public Instant nextStatistics(PlatformAccount account) {
        if (!separateStatistics(account)) {
            return nextFullSync(account);
        }
        return account.getStatisticsAttemptedAt() == null ? null
                : account.getStatisticsAttemptedAt().plus(properties.statisticsInterval());
    }

    public boolean fullSyncDue(PlatformAccount account, Instant now) {
        // Checked directly: nextFullSync then answers the clock's instant, a moment after the planner's "now".
        if (todaysTotalsMissing(account)) {
            return true;
        }
        Instant next = nextFullSync(account);
        return next == null || !next.isAfter(now);
    }

    public boolean statisticsDue(PlatformAccount account, Instant now) {
        if (!separateStatistics(account)) {
            return false;
        }
        Instant next = nextStatistics(account);
        return next == null || !next.isAfter(now);
    }

    /** Whether the current statistics of the account's content (video views, likes, comments) have their own track. */
    public boolean separateContentStatistics(PlatformAccount account) {
        return registry.isImplemented(account.getPlatform())
                && registry.collector(account.getPlatform()).supportsContentStatisticsSync();
    }

    /** When the next content-statistics refresh is due; null when it never ran (due now) or has no track of its own. */
    public Instant nextContentStatistics(PlatformAccount account) {
        if (!separateContentStatistics(account) || account.getContentStatisticsAttemptedAt() == null) {
            return null;
        }
        return account.getContentStatisticsAttemptedAt().plus(properties.contentStatisticsInterval());
    }

    public boolean contentStatisticsDue(PlatformAccount account, Instant now) {
        if (!separateContentStatistics(account)) {
            return false;
        }
        Instant next = nextContentStatistics(account);
        return next == null || !next.isAfter(now);
    }

    /**
     * Whether older daily analytics should be read again (history refresh): an authorized account with stored daily
     * values, on a platform that revises older days, whose last full read (history refresh or full backfill) is
     * {@code history-refresh-interval} old or was never recorded.
     */
    public boolean historyRefreshDue(PlatformAccount account, Instant now) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED || account.getDataAvailableThrough() == null
                || !registry.isImplemented(account.getPlatform())
                || !registry.dataPolicy(account.getPlatform()).revisesHistory()) {
            return false;
        }
        String last = syncState.findAll(account.getId()).get(AccountSyncStateRepository.HISTORY_REFRESHED_AT);
        if (last == null) {
            return true;
        }
        try {
            return !Instant.parse(last).plus(properties.historyRefreshInterval()).isAfter(now);
        } catch (java.time.format.DateTimeParseException e) {
            return true;
        }
    }

    /** Statistics older than the minimum age (or never read) may be refreshed when the dashboard opens. */
    public boolean statisticsStale(PlatformAccount account, Instant now) {
        Instant last = account.getStatisticsAttemptedAt();
        return last == null || !last.plus(properties.statisticsMinAge()).isAfter(now);
    }

    public LocalDate today(PlatformAccount account) {
        return LocalDate.now(clock.withZone(account.zoneId()));
    }
}
