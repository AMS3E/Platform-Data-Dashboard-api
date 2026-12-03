package com.dashboard.platform.synchronization.service.impl;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.AnalyticsOutcome;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.account.service.StatisticsOutcome;
import com.dashboard.platform.account.service.SyncOutcome;
import com.dashboard.platform.analytics.service.AnalyticsNormalizationService;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.analytics.service.NormalizationResult;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.event.ConnectionAuthorizationLostEvent;
import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AccountProfile;
import com.dashboard.platform.integration.spi.AvailabilityCheck;
import com.dashboard.platform.integration.spi.CollectionRequest;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.DataCategory;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.integration.spi.QuotaExhaustedException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.StatisticsResult;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.support.ApiCallRecorder;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.synchronization.entity.LogLevel;
import com.dashboard.platform.synchronization.entity.SyncJob;
import com.dashboard.platform.synchronization.entity.SyncLog;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import com.dashboard.platform.synchronization.repository.AccountSyncStateRepository;
import com.dashboard.platform.synchronization.repository.SyncJobRepository;
import com.dashboard.platform.synchronization.repository.SyncLogRepository;
import com.dashboard.platform.synchronization.service.PlatformDataCollectionService;
import com.dashboard.platform.synchronization.support.BackoffPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Runs one claimed job outside a long database transaction (platform calls can be slow). Progress, cursors and
 * outcomes are written in short transactions so a crash resumes from the last stored cursor.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformDataCollectionServiceImpl implements PlatformDataCollectionService {

    private static final String ACCOUNT_PHASE = "account:";
    /** State key: when the content phase (videos, posts, per-video analytics, bulk reports) last completed. */
    static final String CONTENT_REFRESHED_AT = "sync.contentRefreshedAt";
    private static final String CONTENT_PHASE = "content:";
    /** Report files (YouTube Reporting API), read at the end of every run, also when the content phase is skipped. */
    private static final String REPORTS_PHASE = "reports:";
    /** Current statistics of the content items (Data API), before the content analytics of a full sync. */
    private static final String CONTENT_STATISTICS_PHASE = "cstats:";
    /** State key: when a content-statistics run last read the platform's content lists (new and deleted videos). */
    static final String CONTENT_LISTED_AT = "sync.contentListedAt";

    private final SyncJobRepository jobRepository;
    private final SyncLogRepository logRepository;
    private final AccountSyncStateRepository syncStateRepository;
    private final PlatformAccountService accountService;
    private final PlatformConnectionService connectionService;
    private final TokenManagementService tokenManagementService;
    private final PlatformIntegrationRegistry registry;
    private final AnalyticsNormalizationService normalizationService;
    private final DataAvailabilityService dataAvailabilityService;
    private final ApplicationEventPublisher eventPublisher;
    private final SyncProperties properties;
    private final Clock clock;
    /** Latest daily data date seen by the job running on this thread (reported with its outcome). */
    private final ThreadLocal<LocalDate> latest = new ThreadLocal<>();

    @Override
    public void execute(UUID jobId) {
        SyncJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null || job.getStatus() != SyncStatus.RUNNING) {
            return;
        }
        ApiCallRecorder.begin();
        latest.remove();
        try {
            switch (job.getJobType()) {
                case ACCOUNT_METRICS, CONTENT_METRICS, BACKFILL, CHANNEL_STATISTICS, HISTORY_REFRESH -> runAccountSync(job);
                case TOKEN_VALIDATION -> runTokenValidation(job);
                default -> finish(job, SyncStatus.SUCCEEDED, null, null);
            }
        } catch (RateLimitedException e) {
            requeue(job, clock.instant().plus(e.getRetryAfter()), false, "RATE_LIMITED", e);
        } catch (QuotaExhaustedException e) {
            Instant at = e.getResetAt() != null ? e.getResetAt() : clock.instant().plus(Duration.ofHours(1));
            requeue(job, at, false, "QUOTA_EXHAUSTED", e);
        } catch (TokenInvalidException e) {
            authorizationProblem(job, e, false, AccountStatus.NEEDS_REAUTH);
        } catch (InsufficientPermissionException e) {
            authorizationProblem(job, e, true, AccountStatus.PERMISSION_MISSING);
        } catch (PlatformApiException e) {
            if (e.isRetryable()) {
                retryOrFail(job, e.errorCode(), e.getMessage(), e.getPlatformErrorCode());
            } else {
                fail(job, e.errorCode(), e.getMessage(), e.getPlatformErrorCode(), AccountStatus.SYNC_FAILING);
            }
        } catch (RuntimeException e) {
            log.error("Sync job {} failed unexpectedly", jobId, e);
            retryOrFail(job, "INTERNAL_ERROR", "Unexpected error while synchronising.", null);
        } finally {
            latest.remove();
            writeApiCalls(jobId, ApiCallRecorder.drain());
        }
    }

    private void runAccountSync(SyncJob job) {
        PlatformAccount account = accountService.requireById(job.getPlatformAccountId());
        if (account.isRemoved()) {
            finish(job, SyncStatus.CANCELLED, null, null);
            return;
        }
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        PlatformMetricsCollector collector = registry.collector(account.getPlatform());
        AccountContext context = accountService.toContext(account);
        Set<String> warnings = new LinkedHashSet<>();
        Map<String, String> state = new HashMap<>(syncStateRepository.findAll(account.getId()));
        if (job.getJobType() == SyncJobType.CHANNEL_STATISTICS) {
            runStatistics(job, account, collector, context, policy, warnings, state, false);
            finish(job, warnings.isEmpty() ? SyncStatus.SUCCEEDED : SyncStatus.PARTIAL, null,
                    warnings.isEmpty() ? null : String.join(" ", warnings));
            if (account.getConnectionId() != null && context.accessMode() == AccessMode.AUTHORIZED) {
                retryOnConflict(() -> connectionService.markValidated(account.getConnectionId()));
            }
            return;
        }
        if (job.getJobType() == SyncJobType.CONTENT_METRICS) {
            runContentStatisticsJob(job, account, collector, context, policy, warnings, state);
            return;
        }
        LocalDate from = job.getRangeStart() != null ? job.getRangeStart() : LocalDate.now(clock.withZone(account.zoneId()));
        LocalDate to = job.getRangeEnd() != null ? job.getRangeEnd() : from;
        LocalDate earliest = null;
        int pages = 0;

        String cursor = job.getCursor();
        // Platforms with a statistics track read their statistics there; a history import reads everything itself.
        if (cursor == null && collector.supportsStatisticsSync() && job.getJobType() == SyncJobType.BACKFILL) {
            runStatistics(job, account, collector, context, policy, warnings, state, true);
        }
        if (cursor == null || cursor.startsWith(ACCOUNT_PHASE)) {
            String inner = cursor == null ? null : cursor.substring(ACCOUNT_PHASE.length());
            LocalDate reported = null;
            // Newest day the platform returned per metric in this phase (logged: what the API really answered).
            Map<String, LocalDate> newestByMetric = new java.util.TreeMap<>();
            // Current name and avatar, from collectors that read them with their account metrics (TikTok).
            AccountProfile profile = null;
            do {
                CollectionResult result = collector.collectAccountMetrics(
                        new CollectionRequest(context, from, to, emptyToNull(inner), properties.pageBudget(), state));
                reported = later(reported, newestDay(result));
                if (result.profile() != null) {
                    profile = result.profile();
                }
                for (MetricObservation observation : result.observations()) {
                    if (observation.periodType() == PeriodType.DAY) {
                        newestByMetric.merge(observation.metricCode(), observation.periodEnd(),
                                PlatformDataCollectionServiceImpl::later);
                    }
                }
                earliest = store(job, account, result, policy, warnings, earliest, state);
                widenReportedRange(job, result);
                inner = result.nextCursor();
                if (inner != null) {
                    saveCursor(job, ACCOUNT_PHASE + inner);
                }
                if (++pages >= properties.maxPagesPerRun() && inner != null) {
                    pause(job, ACCOUNT_PHASE + inner);
                    return;
                }
            } while (inner != null);
            cursor = contentStatisticsFirst(job, collector) ? CONTENT_STATISTICS_PHASE : CONTENT_PHASE;
            saveCursor(job, cursor);
            recordAccountPhase(job, account, collector, context, reported, from, to, newestByMetric, profile);
            if (job.getJobType() == SyncJobType.HISTORY_REFRESH) {
                // Older daily analytics only: per-video values keep their revision window, report files their own runs.
                syncStateRepository.putAll(account.getId(),
                        Map.of(AccountSyncStateRepository.HISTORY_REFRESHED_AT, clock.instant().toString()));
                completeRun(job, account, policy, context, warnings, earliest);
                return;
            }
        }
        if (cursor.startsWith(CONTENT_STATISTICS_PHASE)) {
            if (!runContentStatistics(job, account, collector, context, policy, warnings, state, true, true, cursor)) {
                return;
            }
            cursor = CONTENT_PHASE;
            saveCursor(job, cursor);
        }
        if (cursor.startsWith(CONTENT_PHASE)) {
            if (!skipContent(job, state)) {
                String inner = cursor.substring(CONTENT_PHASE.length());
                // Items this run already stored (also before a pause): a collector listing an item twice reads it once.
                Set<String> collected = normalizationService.contentCollectedSince(account.getId(), job.getCreatedAt());
                // The stored items: collectors with a separate content-statistics track read analytics for these only;
                // collectors that list everything mark the ones the platform no longer lists as removed (TikTok).
                List<String> known = normalizationService.activeContentIds(account.getId());
                do {
                    CollectionResult result = collector.collectContentMetrics(new CollectionRequest(context, from, to,
                            emptyToNull(inner), properties.pageBudget(), state, collected, known, false));
                    earliest = store(job, account, result, policy, warnings, earliest, state);
                    result.content().forEach(item -> collected.add(item.externalContentId()));
                    inner = result.nextCursor();
                    if (inner != null) {
                        saveCursor(job, CONTENT_PHASE + inner);
                    }
                    if (++pages >= properties.maxPagesPerRun() && inner != null) {
                        pause(job, CONTENT_PHASE + inner);
                        return;
                    }
                } while (inner != null);

                syncStateRepository.putAll(account.getId(), Map.of(CONTENT_REFRESHED_AT, clock.instant().toString()));
                if (job.getJobType() == SyncJobType.BACKFILL && context.accessMode() == AccessMode.AUTHORIZED
                        && coversFullHistory(from, to, policy)) {
                    // A full import has just read every older day, so the next history refresh is an interval away.
                    syncStateRepository.putAll(account.getId(), Map.of(
                            AccountSyncStateRepository.BACKFILL_VERSION, String.valueOf(policy.backfillVersion()),
                            AccountSyncStateRepository.HISTORY_REFRESHED_AT, clock.instant().toString()));
                }
            }
            cursor = REPORTS_PHASE;
            saveCursor(job, cursor);
        }
        if (cursor.startsWith(REPORTS_PHASE) && collector.supportsReportFiles()) {
            // New report files are looked for on every run: YouTube posts impressions on its own schedule.
            String inner = cursor.substring(REPORTS_PHASE.length());
            do {
                CollectionResult result = collector.collectReportFiles(new CollectionRequest(context, from, to,
                        emptyToNull(inner), properties.pageBudget(), state));
                earliest = store(job, account, result, policy, warnings, earliest, state);
                inner = result.nextCursor();
                if (inner != null) {
                    saveCursor(job, REPORTS_PHASE + inner);
                }
                if (++pages >= properties.maxPagesPerRun() && inner != null) {
                    pause(job, REPORTS_PHASE + inner);
                    return;
                }
            } while (inner != null);
        }
        completeRun(job, account, policy, context, warnings, earliest);
    }

    private void completeRun(SyncJob job, PlatformAccount account, PlatformDataPolicy policy, AccountContext context,
            Set<String> warnings, LocalDate earliest) {
        SyncStatus status = warnings.isEmpty() ? SyncStatus.SUCCEEDED : SyncStatus.PARTIAL;
        finish(job, status, null, warnings.isEmpty() ? null : String.join(" ", warnings));
        LocalDate newest = latest.get();
        retryOnConflict(() -> accountService.applySyncOutcome(account.getId(),
                new SyncOutcome(true, clock.instant(), null, null, earliest, newest)));
        if (account.getConnectionId() != null) {
            retryOnConflict(() -> connectionService.markValidated(account.getConnectionId()));
        }
    }

    /**
     * Reads the current statistics and stores them with their own outcome. Within a full sync ({@code tolerant}) a
     * failure is recorded and the daily analytics still run; lost authorization always ends the job. A
     * statistics-only job lets every failure go to the job's retry handling.
     */
    private void runStatistics(SyncJob job, PlatformAccount account, PlatformMetricsCollector collector,
            AccountContext context, PlatformDataPolicy policy, Set<String> warnings, Map<String, String> state,
            boolean tolerant) {
        try {
            StatisticsResult result = collector.collectStatistics(context);
            store(job, account, result.asCollectionResult(), policy, warnings, null, state);
            retryOnConflict(() -> accountService.recordStatistics(account.getId(),
                    StatisticsOutcome.success(clock.instant(), result.profile())));
            log(job.getId(), LogLevel.INFO, "STATISTICS_SYNCED", null,
                    "Current statistics retrieved (" + result.observations().size() + " values).");
        } catch (TokenInvalidException | InsufficientPermissionException e) {
            throw e;
        } catch (PlatformApiException e) {
            if (!tolerant) {
                throw e;
            }
            retryOnConflict(() -> accountService.recordStatistics(account.getId(),
                    StatisticsOutcome.failure(clock.instant(), truncate(e.getMessage()))));
            warnings.add("The current statistics could not be read (" + e.getMessage() + ").");
            log(job.getId(), LogLevel.WARN, "STATISTICS_FAILED", e.getPlatformErrorCode(),
                    "Current statistics could not be read; the daily analytics continue. " + e.getMessage());
        }
    }

    /**
     * A content-statistics job: the channel's current statistics, then its content items' (Data API only, no
     * analytics). A failure of the channel statistics is recorded and the videos still run; a failure of the videos
     * goes to the job's retry handling and is recorded as a content-statistics error, never as an analytics one.
     */
    private void runContentStatisticsJob(SyncJob job, PlatformAccount account, PlatformMetricsCollector collector,
            AccountContext context, PlatformDataPolicy policy, Set<String> warnings, Map<String, String> state) {
        if (!collector.supportsContentStatisticsSync()) {
            finish(job, SyncStatus.SUCCEEDED, null, null);
            return;
        }
        String cursor = job.getCursor();
        if (cursor == null) {
            if (collector.supportsStatisticsSync()) {
                runStatistics(job, account, collector, context, policy, warnings, state, true);
            }
            cursor = CONTENT_STATISTICS_PHASE;
        }
        boolean lists = job.getTrigger() != SyncTrigger.SCHEDULED || contentListDue(state);
        if (!runContentStatistics(job, account, collector, context, policy, warnings, state, lists, false, cursor)) {
            return;
        }
        finish(job, warnings.isEmpty() ? SyncStatus.SUCCEEDED : SyncStatus.PARTIAL, null,
                warnings.isEmpty() ? null : String.join(" ", warnings));
        if (account.getConnectionId() != null && context.accessMode() == AccessMode.AUTHORIZED) {
            retryOnConflict(() -> connectionService.markValidated(account.getConnectionId()));
        }
    }

    /**
     * Reads the current statistics of the account's content items until done; false when the job paused after the
     * page budget (it resumes from the stored cursor). With {@code lists} the platform's content lists are read first
     * (new videos), then every stored item not read yet in this run is refreshed; items the platform no longer returns
     * are marked removed. Within a full sync ({@code tolerant}) a failure is recorded and the run continues; lost
     * authorization always ends the job.
     */
    private boolean runContentStatistics(SyncJob job, PlatformAccount account, PlatformMetricsCollector collector,
            AccountContext context, PlatformDataPolicy policy, Set<String> warnings, Map<String, String> state,
            boolean lists, boolean tolerant, String cursor) {
        String inner = cursor.length() > CONTENT_STATISTICS_PHASE.length()
                ? cursor.substring(CONTENT_STATISTICS_PHASE.length()) : null;
        // Items this run already read (also before a pause): each item is asked for once per run.
        Set<String> collected = normalizationService.contentCollectedSince(account.getId(), job.getCreatedAt());
        LocalDate today = LocalDate.now(clock.withZone(account.zoneId()));
        int pages = 0;
        int removed = 0;
        try {
            do {
                CollectionResult result = collector.collectContentStatistics(new CollectionRequest(context, today, today,
                        emptyToNull(inner), properties.pageBudget(), state, collected,
                        normalizationService.activeContentIds(account.getId()), lists));
                store(job, account, result, policy, warnings, null, state);
                result.content().forEach(item -> collected.add(item.externalContentId()));
                removed += result.removedContentIds().size();
                inner = result.nextCursor();
                if (inner != null) {
                    saveCursor(job, CONTENT_STATISTICS_PHASE + inner);
                }
                if (++pages >= properties.maxPagesPerRun() && inner != null) {
                    pause(job, CONTENT_STATISTICS_PHASE + inner);
                    return false;
                }
            } while (inner != null);
        } catch (TokenInvalidException | InsufficientPermissionException e) {
            throw e;
        } catch (PlatformApiException e) {
            if (!tolerant) {
                throw e;
            }
            retryOnConflict(() -> accountService.recordContentStatistics(account.getId(),
                    StatisticsOutcome.failure(clock.instant(), truncate(e.getMessage()))));
            warnings.add("The current video statistics could not be read (" + e.getMessage() + ").");
            log(job.getId(), LogLevel.WARN, "CONTENT_STATISTICS_FAILED", e.getPlatformErrorCode(),
                    "Current video statistics could not be read; the analytics continue. " + e.getMessage());
            return true;
        }
        Instant now = clock.instant();
        if (lists) {
            syncStateRepository.putAll(account.getId(), Map.of(CONTENT_LISTED_AT, now.toString()));
            state.put(CONTENT_LISTED_AT, now.toString());
        }
        retryOnConflict(() -> accountService.recordContentStatistics(account.getId(),
                StatisticsOutcome.success(now, null)));
        log(job.getId(), LogLevel.INFO, "CONTENT_STATISTICS_SYNCED", null, "Current statistics of " + collected.size()
                + " content items retrieved" + (lists ? " (content lists read)" : "")
                + (removed > 0 ? "; " + removed + " no longer returned by the platform, marked removed." : "."));
        return true;
    }

    /**
     * A history import reads the content lists itself (its per-video analytics need the videos); every other run
     * leaves the lists to the statistics track (a manual sync queues a statistics refresh beside it).
     */
    private static boolean contentStatisticsFirst(SyncJob job, PlatformMetricsCollector collector) {
        return collector.supportsContentStatisticsSync() && job.getJobType() == SyncJobType.BACKFILL;
    }

    /**
     * Runs an update of the account or connection row again when it lost an optimistic-lock race: a statistics job
     * and an analytics job of the same account run at the same time and may record their outcomes at once.
     */
    private static void retryOnConflict(Runnable update) {
        for (int attempt = 1; ; attempt++) {
            try {
                update.run();
                return;
            } catch (org.springframework.dao.OptimisticLockingFailureException e) {
                if (attempt >= 3) {
                    throw e;
                }
            }
        }
    }

    /** Whether a scheduled content-statistics run should also read the content lists (10 % margin, like skipContent). */
    private boolean contentListDue(Map<String, String> state) {
        String last = state.get(CONTENT_LISTED_AT);
        if (last == null) {
            return true;
        }
        try {
            Duration due = properties.contentListInterval().multipliedBy(9).dividedBy(10);
            return !Instant.parse(last).isAfter(clock.instant().minus(due));
        } catch (java.time.format.DateTimeParseException e) {
            return true;
        }
    }

    /**
     * Records the finished account phase: current statistics (and the profile the collector read, if any) for platforms
     * that read them with their analytics, and for accounts with daily data how far the platform has published and
     * which days are still pending (every day after the newest stored one up to the run's last day). Pending days are
     * never stored; later runs ask for them.
     */
    private void recordAccountPhase(SyncJob job, PlatformAccount account, PlatformMetricsCollector collector,
            AccountContext context, LocalDate reported, LocalDate from, LocalDate to,
            Map<String, LocalDate> newestByMetric, AccountProfile profile) {
        Instant now = clock.instant();
        if (!collector.supportsStatisticsSync()) {
            retryOnConflict(() -> accountService.recordStatistics(account.getId(), StatisticsOutcome.success(now, profile)));
        }
        if (context.accessMode() != AccessMode.AUTHORIZED) {
            return;
        }
        if (collector.dataCategories().isEmpty()) {
            // Platforms without categories of their own: their one category is what the account phase asked for.
            dataAvailabilityService.recordChecks(account, job.getId(),
                    List.of(AvailabilityCheck.ok(DataCategory.DAILY.key(), from, to)));
        }
        LocalDate stored = latest.get() != null ? latest.get() : account.getDataAvailableThrough();
        LocalDate pendingFrom = stored == null || !stored.isBefore(to) ? null : stored.plusDays(1);
        retryOnConflict(() -> accountService.recordAnalytics(account.getId(),
                new AnalyticsOutcome(now, null, reported, stored, pendingFrom, pendingFrom == null ? null : to)));
        String platform = account.getPlatform().displayName();
        String message = reported == null
                ? platform + " returned no daily values for " + from + " to " + to + "."
                : platform + " returned daily values up to " + reported + ".";
        if (pendingFrom != null) {
            message += " Not released by the platform yet: " + pendingFrom + (pendingFrom.equals(to) ? "" : " to " + to)
                    + "; asked for again by the next runs.";
        }
        message += newestDayPerMetric(newestByMetric);
        log(job.getId(), LogLevel.INFO, "ANALYTICS_SYNCED", null, message);
    }

    /**
     * Widens the job's reported range (first and last day the platform returned daily values for in the account
     * phase) with one collector result. Stored per call, so a paused or resumed job keeps what earlier calls saw.
     */
    private void widenReportedRange(SyncJob job, CollectionResult result) {
        LocalDate oldest = null;
        LocalDate newest = null;
        for (MetricObservation observation : result.observations()) {
            if (observation.periodType() == PeriodType.DAY) {
                oldest = earlier(oldest, observation.periodStart());
                newest = later(newest, observation.periodEnd());
            }
        }
        if (oldest == null) {
            return;
        }
        LocalDate first = oldest;
        LocalDate last = newest;
        updateJob(job.getId(), j -> {
            j.setReportedFrom(earlier(j.getReportedFrom(), first));
            j.setReportedTo(later(j.getReportedTo(), last));
            return j;
        });
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isBefore(a) ? a : b;
    }

    /**
     * " Newest day per metric: 2026-11-15 for all 19." or " Newest day per metric: 2026-11-16: views, watch_time;
     * 2026-11-15: likes, …" (metric codes without the platform prefix, newest day first); empty without daily values.
     */
    static String newestDayPerMetric(Map<String, LocalDate> newestByMetric) {
        if (newestByMetric.isEmpty()) {
            return "";
        }
        Map<LocalDate, List<String>> byDay = new java.util.TreeMap<>(java.util.Comparator.reverseOrder());
        newestByMetric.forEach((code, day) -> byDay.computeIfAbsent(day, d -> new ArrayList<>())
                .add(code.substring(code.indexOf('.') + 1)));
        if (byDay.size() == 1) {
            return " Newest day per metric: " + byDay.keySet().iterator().next() + " for all " + newestByMetric.size()
                    + ".";
        }
        StringBuilder text = new StringBuilder(" Newest day per metric: ");
        byDay.forEach((day, codes) -> text.append(day).append(": ").append(String.join(", ", codes)).append("; "));
        return text.substring(0, text.length() - 2) + ".";
    }

    /** Newest daily period in a collector result (null when it holds no daily values). */
    private static LocalDate newestDay(CollectionResult result) {
        LocalDate newest = null;
        for (MetricObservation observation : result.observations()) {
            if (observation.periodType() == PeriodType.DAY) {
                newest = later(newest, observation.periodEnd());
            }
        }
        return newest;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isAfter(a) ? a : b;
    }

    /**
     * Scheduled runs refresh account values (today's partial values, live counts) and leave the content lists,
     * per-video analytics and bulk reports to a run at most every content-refresh-interval (with a 10 % margin, so a
     * run that comes back after exactly one interval is not skipped). Manual syncs and backfills always include
     * content.
     */
    private boolean skipContent(SyncJob job, Map<String, String> state) {
        if (job.getJobType() != SyncJobType.ACCOUNT_METRICS || job.getTrigger() != SyncTrigger.SCHEDULED) {
            return false;
        }
        String last = state.get(CONTENT_REFRESHED_AT);
        if (last == null) {
            return false;
        }
        try {
            Duration due = properties.contentRefreshInterval().multipliedBy(9).dividedBy(10);
            return java.time.Instant.parse(last).isAfter(clock.instant().minus(due));
        } catch (java.time.format.DateTimeParseException e) {
            return false;
        }
    }

    /**
     * Whether a backfill read the whole history the policy asks for. A public account upgraded to authorized while its
     * one-day public backfill was still queued runs that job as authorized; it must not count as the full backfill.
     */
    private boolean coversFullHistory(LocalDate from, LocalDate to, PlatformDataPolicy policy) {
        long expected = policy.backfillFullHistory() ? policy.maxHistory().toDays()
                : Math.min(policy.maxHistory().toDays(), properties.defaultBackfillDays());
        return java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1 >= expected - 7;
    }

    private LocalDate store(SyncJob job, PlatformAccount account, CollectionResult result, PlatformDataPolicy policy,
            Set<String> warnings, LocalDate earliest, Map<String, String> state) {
        NormalizationResult normalized = normalizationService.persist(account, result, job.getId(), policy.settlingDays());
        warnings.addAll(normalized.warnings());
        // After the data is stored, so the category's newest day and observed delay include it.
        dataAvailabilityService.recordChecks(account, job.getId(), result.availabilityChecks());
        if (normalized.latestDataDate() != null) {
            latest.set(normalized.latestDataDate());
        }
        if (!result.stateUpdates().isEmpty()) {
            // Written only after the data it describes is stored, so a crash re-reads instead of skipping.
            syncStateRepository.putAll(account.getId(), result.stateUpdates());
            state.putAll(result.stateUpdates());
        }
        updateJob(job.getId(), j -> {
            j.setRecordsWritten(j.getRecordsWritten() + normalized.total());
            j.setApiCalls(j.getApiCalls() + result.apiCalls());
            j.setQuotaUnits(j.getQuotaUnits() + result.quotaUnits());
            j.setLockedUntil(clock.instant().plus(properties.leaseDuration()));
            return j;
        });
        return normalized.earliestDataDate() != null ? normalized.earliestDataDate() : earliest;
    }

    private void runTokenValidation(SyncJob job) {
        PlatformConnection connection = connectionService.requireById(job.getConnectionId());
        if (!connection.isUsable()) {
            finish(job, SyncStatus.CANCELLED, null, null);
            return;
        }
        registry.discoverer(connection.getPlatform())
                .discover(tokenManagementService.connectionTokens(connection.getId(), connection.getPlatform())
                        .withIdentity(connection.getExternalUserId(), connection.getExternalUserName()));
        retryOnConflict(() -> connectionService.markValidated(connection.getId()));
        finish(job, SyncStatus.SUCCEEDED, null, null);
    }

    private void authorizationProblem(SyncJob job, PlatformApiException e, boolean permissionIssue,
            AccountStatus accountStatus) {
        UUID connectionId = job.getConnectionId();
        if (connectionId == null && job.getPlatformAccountId() != null) {
            connectionId = accountService.requireById(job.getPlatformAccountId()).getConnectionId();
        }
        if (connectionId != null) {
            boolean revoked = e instanceof TokenInvalidException invalid && invalid.isRevoked();
            eventPublisher.publishEvent(new ConnectionAuthorizationLostEvent(connectionId, revoked, permissionIssue,
                    e.getMessage()));
        }
        fail(job, e.errorCode(), e.getMessage(), e.getPlatformErrorCode(), accountStatus);
    }

    private void retryOrFail(SyncJob job, String code, String message, String platformCode) {
        SyncJob current = jobRepository.findById(job.getId()).orElse(job);
        int attempt = current.getAttempt() + 1;
        if (attempt >= current.getMaxAttempts()) {
            fail(job, code, message, platformCode, AccountStatus.SYNC_FAILING);
            return;
        }
        Duration delay = BackoffPolicy.delay(attempt, properties.baseBackoff(), properties.maxBackoff());
        updateJob(job.getId(), j -> {
            j.setAttempt((short) attempt);
            j.setStatus(SyncStatus.QUEUED);
            j.setNextAttemptAt(clock.instant().plus(delay));
            j.setLockedBy(null);
            j.setLockedUntil(null);
            j.setErrorCode(code);
            j.setErrorMessage(truncate(message));
            return j;
        });
        log(job.getId(), LogLevel.WARN, "RETRY_SCHEDULED", platformCode,
                "Attempt " + attempt + " failed (" + code + "); retrying in " + delay.toSeconds() + "s.");
    }

    private void requeue(SyncJob job, Instant at, boolean countAttempt, String event, PlatformApiException e) {
        updateJob(job.getId(), j -> {
            if (countAttempt) {
                j.setAttempt((short) (j.getAttempt() + 1));
            }
            j.setStatus(SyncStatus.QUEUED);
            j.setNextAttemptAt(at);
            j.setLockedBy(null);
            j.setLockedUntil(null);
            return j;
        });
        log(job.getId(), LogLevel.WARN, event, e.getPlatformErrorCode(), e.getMessage() + " Next attempt at " + at + ".");
    }

    /**
     * Ends the job as failed and records which data it concerned: a statistics-only or content-statistics job records
     * its own error and changes the account's status only when authorization was lost (the daily analytics are unaffected); a full sync
     * that failed before its account phase finished records an analytics error.
     */
    private void fail(SyncJob job, String code, String message, String platformCode, AccountStatus accountStatus) {
        String cursor = jobRepository.findById(job.getId()).map(SyncJob::getCursor).orElse(job.getCursor());
        finish(job, SyncStatus.FAILED, code, message);
        log(job.getId(), LogLevel.ERROR, "FAILED", platformCode, message);
        UUID accountId = job.getPlatformAccountId();
        if (accountId == null) {
            return;
        }
        Instant now = clock.instant();
        if (job.getJobType() == SyncJobType.CHANNEL_STATISTICS) {
            retryOnConflict(() -> accountService.recordStatistics(accountId,
                    StatisticsOutcome.failure(now, truncate(message))));
            if (accountStatus == AccountStatus.SYNC_FAILING) {
                return;
            }
        } else if (job.getJobType() == SyncJobType.CONTENT_METRICS) {
            retryOnConflict(() -> accountService.recordContentStatistics(accountId,
                    StatisticsOutcome.failure(now, truncate(message))));
            if (accountStatus == AccountStatus.SYNC_FAILING) {
                return;
            }
        } else if (cursor == null || cursor.startsWith(ACCOUNT_PHASE)) {
            retryOnConflict(() -> accountService.recordAnalytics(accountId,
                    AnalyticsOutcome.failure(now, truncate(message))));
        }
        retryOnConflict(() -> accountService.applySyncOutcome(accountId,
                new SyncOutcome(false, now, accountStatus, truncate(message), null)));
    }

    private void finish(SyncJob job, SyncStatus status, String code, String message) {
        updateJob(job.getId(), j -> {
            j.setStatus(status);
            j.setFinishedAt(clock.instant());
            j.setLockedBy(null);
            j.setLockedUntil(null);
            j.setErrorCode(code);
            j.setErrorMessage(truncate(message));
            return j;
        });
        if (status == SyncStatus.SUCCEEDED || status == SyncStatus.PARTIAL) {
            log(job.getId(), status == SyncStatus.PARTIAL ? LogLevel.WARN : LogLevel.INFO, "COMPLETED", null, message);
        }
    }

    private void pause(SyncJob job, String cursor) {
        updateJob(job.getId(), j -> {
            j.setCursor(cursor);
            j.setStatus(SyncStatus.QUEUED);
            j.setNextAttemptAt(clock.instant().plusSeconds(5));
            j.setLockedBy(null);
            j.setLockedUntil(null);
            return j;
        });
        log(job.getId(), LogLevel.INFO, "PAGE_FETCHED", null, "Paused after the page budget; will resume from the cursor.");
    }

    private void saveCursor(SyncJob job, String cursor) {
        updateJob(job.getId(), j -> {
            j.setCursor(cursor);
            return j;
        });
    }

    private void updateJob(UUID jobId, Function<SyncJob, SyncJob> change) {
        jobRepository.findById(jobId).ifPresent(j -> jobRepository.save(change.apply(j)));
    }

    private void writeApiCalls(UUID jobId, List<ApiCallRecorder.ApiCall> calls) {
        if (calls.isEmpty()) {
            return;
        }
        List<SyncLog> logs = new ArrayList<>();
        Instant now = clock.instant();
        for (ApiCallRecorder.ApiCall call : calls) {
            logs.add(SyncLog.builder().syncJobId(jobId).occurredAt(now)
                    .level(call.status() >= 400 || call.status() == 0 ? LogLevel.WARN : LogLevel.INFO)
                    .event("API_CALL").httpMethod(call.method()).endpoint(call.path())
                    .httpStatus(call.status() == 0 ? null : call.status()).durationMs((int) call.durationMs()).build());
        }
        logRepository.saveAll(logs);
    }

    private void log(UUID jobId, LogLevel level, String event, String platformCode, String message) {
        logRepository.save(SyncLog.builder().syncJobId(jobId).occurredAt(clock.instant()).level(level).event(event)
                .platformErrorCode(platformCode).message(truncate(message)).build());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static String truncate(String value) {
        return value == null ? null : value.length() > 1000 ? value.substring(0, 1000) : value;
    }
}
