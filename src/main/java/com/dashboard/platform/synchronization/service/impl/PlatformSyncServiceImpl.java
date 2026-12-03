package com.dashboard.platform.synchronization.service.impl;

import com.dashboard.platform.account.dto.AccountScope;
import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.analytics.dto.DataAvailabilityState;
import com.dashboard.platform.analytics.dto.response.DataCategoryAvailabilityResponse;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authorization.Permissions;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.AccountRemovedEvent;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.ForbiddenException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.security.AuthenticatedUser;
import com.dashboard.platform.synchronization.dto.SyncState;
import com.dashboard.platform.synchronization.dto.request.SyncJobSearchRequest;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import com.dashboard.platform.synchronization.dto.response.BulkSyncResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobDetailResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobResponse;
import com.dashboard.platform.synchronization.entity.SyncJob;
import com.dashboard.platform.synchronization.entity.SyncLog;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import com.dashboard.platform.synchronization.mapper.SyncJobMapper;
import com.dashboard.platform.synchronization.repository.AccountSyncStateRepository;
import com.dashboard.platform.synchronization.repository.SyncJobQueueRepository;
import com.dashboard.platform.synchronization.repository.SyncJobRepository;
import com.dashboard.platform.synchronization.repository.SyncLogRepository;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import com.dashboard.platform.synchronization.support.SyncSchedule;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Service
@RequiredArgsConstructor
public class PlatformSyncServiceImpl implements PlatformSyncService {

    private static final Set<SyncStatus> ACTIVE = EnumSet.of(SyncStatus.QUEUED, SyncStatus.RUNNING);
    private static final Set<SyncStatus> SUCCESSFUL = EnumSet.of(SyncStatus.SUCCEEDED, SyncStatus.PARTIAL);
    private static final UUID NO_ACCOUNT = new UUID(0, 0);

    private final SyncJobRepository jobRepository;
    private final SyncJobQueueRepository queueRepository;
    private final SyncLogRepository logRepository;
    private final AccountSyncStateRepository syncStateRepository;
    private final PlatformAccountRepository accountRepository;
    private final PlatformConnectionService connectionService;
    private final PlatformIntegrationRegistry registry;
    private final SyncJobMapper mapper;
    private final SyncProperties properties;
    private final AuditLogService auditLogService;
    private final SyncSchedule schedule;
    private final DataAvailabilityService dataAvailabilityService;
    private final Clock clock;

    /**
     * Queues the first import. An account has one active job at most: a waiting statistics refresh or scheduled sync
     * (a public channel that was just upgraded to full analytics, for example) becomes the import.
     */
    @Override
    @Transactional
    public UUID queueInitialSync(UUID ownerUserId, UUID accountId, PlatformCode platform) {
        PlatformAccount account = accountRepository.findById(accountId)
                .orElseThrow(() -> new NotFoundException("Account not found."));
        LocalDate[] range = initialRange(account);
        Optional<UUID> queued = queueRepository.enqueueAccountJob(ownerUserId, accountId, account.getConnectionId(),
                platform.id(), SyncJobType.BACKFILL.name(), SyncTrigger.INITIAL.name(), 5, ownerUserId, range[0],
                range[1], properties.maxAttempts());
        if (queued.isPresent()) {
            return queued.get();
        }
        jobRepository.upgradeWaitingJob(accountId, SyncJobType.BACKFILL, SyncTrigger.INITIAL, (short) 5, ownerUserId,
                range[0], range[1], clock.instant());
        return activeJob(accountId).map(SyncJob::getId).orElse(null);
    }

    @Override
    @Transactional
    public SyncJobResponse triggerManual(UUID ownerUserId, UUID accountId) {
        PlatformAccount account = accountRepository.findByIdAndOwnerUserIdAndRemovedAtIsNull(accountId, ownerUserId)
                .orElseThrow(() -> new NotFoundException("Account not found."));
        if (needsReauthorization(account)) {
            throw new ConflictException("platform-token-expired",
                    "This account must be re-authorized before it can be synchronised.");
        }
        return queueManual(ownerUserId, account).orElseThrow(() -> new ConflictException("sync-already-running",
                "A synchronisation is already queued or running."));
    }

    @Override
    @Transactional
    public BulkSyncResponse triggerManualForConnection(UUID ownerUserId, UUID connectionId) {
        PlatformConnection connection = connectionService.requireOwned(ownerUserId, connectionId);
        return queueManualAll(ownerUserId, accountRepository.findByConnectionIdAndRemovedAtIsNull(connection.getId()));
    }

    @Override
    @Transactional
    public BulkSyncResponse triggerManualForOwner(UUID ownerUserId, Set<PlatformCode> platforms, Set<UUID> accountIds) {
        Set<PlatformCode> filter = platforms == null || platforms.isEmpty() ? EnumSet.allOf(PlatformCode.class) : platforms;
        List<PlatformAccount> accounts = accountIds == null || accountIds.isEmpty()
                ? accountRepository.findOwnedActive(ownerUserId, filter)
                : accountRepository.findOwnedActiveByIds(ownerUserId, accountIds).stream()
                        .filter(a -> filter.contains(a.getPlatform())).toList();
        return queueManualAll(ownerUserId, accounts);
    }

    /** Queues what can be queued; accounts that need re-authorization or already have a job are only counted. */
    private BulkSyncResponse queueManualAll(UUID ownerUserId, List<PlatformAccount> accounts) {
        List<SyncJobResponse> jobs = new ArrayList<>();
        int requested = 0;
        int running = 0;
        int reauthorize = 0;
        for (PlatformAccount account : accounts) {
            if (!ownerUserId.equals(account.getOwnerUserId()) || account.isRemoved()) {
                continue;
            }
            requested++;
            if (needsReauthorization(account)) {
                reauthorize++;
            } else {
                Optional<SyncJobResponse> job = queueManual(ownerUserId, account);
                if (job.isPresent()) {
                    jobs.add(job.get());
                } else {
                    running++;
                }
            }
        }
        return new BulkSyncResponse(requested, jobs.size(), running, reauthorize, List.copyOf(jobs));
    }

    /**
     * Queues the manual sync (analytics track), or turns the account's waiting scheduled sync into it; empty when
     * another analytics job is running or waiting. Where the platform reads statistics separately, a manual refresh of
     * the channel's and its videos' statistics is queued beside it (statistics track), unless one is already active.
     */
    private Optional<SyncJobResponse> queueManual(UUID ownerUserId, PlatformAccount account) {
        boolean backfill = needsBackfill(account);
        LocalDate[] range = backfill ? initialRange(account) : incrementalRange(account);
        SyncJobType type = backfill ? SyncJobType.BACKFILL : SyncJobType.ACCOUNT_METRICS;
        UUID accountId = account.getId();
        Optional<UUID> jobId = queueRepository.enqueueAccountJob(ownerUserId, accountId, account.getConnectionId(),
                account.getPlatform().id(), type.name(), SyncTrigger.MANUAL.name(), 10, ownerUserId, range[0], range[1],
                properties.maxAttempts());
        if (jobId.isEmpty() && jobRepository.upgradeWaitingJob(accountId, type, SyncTrigger.MANUAL, (short) 10,
                ownerUserId, range[0], range[1], clock.instant()) > 0) {
            jobId = activeJob(accountId).map(SyncJob::getId);
        }
        jobId.ifPresent(id -> auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.SYNC_TRIGGERED,
                "ACCOUNT", accountId, AuditOutcome.SUCCESS, Map.of("jobId", id.toString()))));
        if (jobId.isPresent() && !backfill) {
            // A history import reads the statistics itself; a manual sync leaves them to their own track.
            queueContentStatistics(account, SyncTrigger.MANUAL, ownerUserId);
        }
        return jobId.map(id -> mapper.toResponse(jobRepository.findById(id).orElseThrow()));
    }

    private static boolean needsReauthorization(PlatformAccount account) {
        return account.getStatus() == AccountStatus.NEEDS_REAUTH
                || account.getStatus() == AccountStatus.PERMISSION_MISSING;
    }

    @Override
    @Transactional
    public Optional<UUID> queueScheduled(PlatformAccount account) {
        if (jobRepository.existsByPlatformAccountIdAndJobTypeInAndStatusIn(account.getId(), SyncJobType.ANALYTICS_TRACK,
                ACTIVE)) {
            return Optional.empty();
        }
        boolean backfill = needsBackfill(account);
        LocalDate[] range = backfill ? initialRange(account) : incrementalRange(account);
        return queueRepository.enqueueAccountJob(account.getOwnerUserId(), account.getId(), account.getConnectionId(),
                account.getPlatform().id(), (backfill ? SyncJobType.BACKFILL : SyncJobType.ACCOUNT_METRICS).name(),
                SyncTrigger.SCHEDULED.name(), 0, null, range[0], range[1], properties.maxAttempts());
    }

    @Override
    @Transactional
    public Optional<UUID> queueHistoryRefresh(PlatformAccount account) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED || needsBackfill(account)
                || jobRepository.existsByPlatformAccountIdAndJobTypeInAndStatusIn(account.getId(),
                        SyncJobType.ANALYTICS_TRACK, ACTIVE)) {
            return Optional.empty();
        }
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        LocalDate end = lastDay(policy, account);
        LocalDate from = end.minusDays(Math.max(properties.historyRefreshDays() - 1L, 0));
        LocalDate earliestAllowed = end.minusDays(Math.max(policy.maxHistory().toDays() - 1, 0));
        if (from.isBefore(earliestAllowed)) {
            from = earliestAllowed;
        }
        // Nothing older than the account's first stored day exists to be revised.
        if (account.getHistoryAvailableFrom() != null && from.isBefore(account.getHistoryAvailableFrom())) {
            from = account.getHistoryAvailableFrom().isAfter(end) ? end : account.getHistoryAvailableFrom();
        }
        return queueRepository.enqueueAccountJob(account.getOwnerUserId(), account.getId(), account.getConnectionId(),
                account.getPlatform().id(), SyncJobType.HISTORY_REFRESH.name(), SyncTrigger.SCHEDULED.name(), 0, null,
                from, end, properties.maxAttempts());
    }

    @Override
    @Transactional
    public Optional<UUID> queueStatistics(PlatformAccount account, SyncTrigger trigger, UUID requestedBy) {
        if (!schedule.separateStatistics(account) || jobRepository.existsByPlatformAccountIdAndJobTypeInAndStatusIn(
                account.getId(), SyncJobType.STATISTICS_TRACK, ACTIVE)) {
            return Optional.empty();
        }
        LocalDate today = schedule.today(account);
        return queueRepository.enqueueAccountJob(account.getOwnerUserId(), account.getId(), account.getConnectionId(),
                account.getPlatform().id(), SyncJobType.CHANNEL_STATISTICS.name(), trigger.name(),
                trigger == SyncTrigger.MANUAL ? 5 : 1, requestedBy, today, today, properties.maxAttempts());
    }

    @Override
    @Transactional
    public Optional<UUID> queueContentStatistics(PlatformAccount account, SyncTrigger trigger, UUID requestedBy) {
        if (!schedule.separateContentStatistics(account) || jobRepository.existsByPlatformAccountIdAndJobTypeInAndStatusIn(
                account.getId(), SyncJobType.STATISTICS_TRACK, ACTIVE)) {
            return Optional.empty();
        }
        LocalDate today = schedule.today(account);
        return queueRepository.enqueueAccountJob(account.getOwnerUserId(), account.getId(), account.getConnectionId(),
                account.getPlatform().id(), SyncJobType.CONTENT_METRICS.name(), trigger.name(),
                trigger == SyncTrigger.MANUAL ? 6 : 1, requestedBy, today, today, properties.maxAttempts());
    }

    @Override
    @Transactional
    public SyncJobResponse triggerContentStatistics(UUID ownerUserId, UUID accountId) {
        PlatformAccount account = accountRepository.findByIdAndOwnerUserIdAndRemovedAtIsNull(accountId, ownerUserId)
                .orElseThrow(() -> new NotFoundException("Account not found."));
        if (!schedule.separateContentStatistics(account)) {
            throw new BadRequestException("statistics-not-separate",
                    account.getPlatform().displayName() + " reads its statistics together with its analytics; use Sync now.");
        }
        if (needsReauthorization(account)) {
            throw new ConflictException("platform-token-expired",
                    "This account must be re-authorized before it can be synchronised.");
        }
        UUID jobId = queueContentStatistics(account, SyncTrigger.MANUAL, ownerUserId).orElseThrow(() ->
                new ConflictException("sync-already-running", "A synchronisation is already queued or running."));
        auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.SYNC_TRIGGERED, "ACCOUNT", accountId,
                AuditOutcome.SUCCESS, Map.of("jobId", jobId.toString(), "jobType", SyncJobType.CONTENT_METRICS.name())));
        return mapper.toResponse(jobRepository.findById(jobId).orElseThrow());
    }

    @Override
    @Transactional
    public BulkSyncResponse refreshStatistics(UUID ownerUserId, Set<PlatformCode> platforms) {
        Set<PlatformCode> filter = platforms == null || platforms.isEmpty() ? EnumSet.allOf(PlatformCode.class) : platforms;
        Instant now = clock.instant();
        List<SyncJobResponse> jobs = new ArrayList<>();
        int requested = 0;
        int running = 0;
        int reauthorize = 0;
        for (PlatformAccount account : accountRepository.findOwnedActive(ownerUserId, filter)) {
            if (account.isRemoved() || !schedule.separateStatistics(account)) {
                continue;
            }
            requested++;
            if (needsReauthorization(account)) {
                reauthorize++;
            } else if (account.isSyncable() && schedule.statisticsStale(account, now)) {
                Optional<UUID> id = queueStatistics(account, SyncTrigger.MANUAL, ownerUserId);
                if (id.isPresent()) {
                    jobs.add(mapper.toResponse(jobRepository.findById(id.get()).orElseThrow()));
                } else {
                    running++;
                }
            }
        }
        return new BulkSyncResponse(requested, jobs.size(), running, reauthorize, List.copyOf(jobs));
    }

    @Override
    @Transactional
    public Optional<UUID> queueTokenValidation(UUID ownerUserId, UUID connectionId, PlatformCode platform) {
        return queueRepository.enqueueConnectionJob(ownerUserId, connectionId, platform.id(),
                SyncJobType.TOKEN_VALIDATION.name(), SyncTrigger.SCHEDULED.name(), 3);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<SyncJobResponse> list(AuthenticatedUser user, SyncJobSearchRequest request, Pageable pageable) {
        boolean allOwners = request.scope() == AccountScope.ALL;
        if (allOwners && !user.hasPermission(Permissions.ACCOUNT_READ_ALL)) {
            throw new ForbiddenException("forbidden", "You do not have permission to view all synchronisation jobs.");
        }
        Set<SyncStatus> statuses = request.status() == null || request.status().isEmpty()
                ? EnumSet.allOf(SyncStatus.class) : request.status();
        Pageable page = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return PageResponse.from(jobRepository.search(allOwners, user.id(), statuses, request.accountId() != null,
                request.accountId() != null ? request.accountId() : NO_ACCOUNT, page), mapper::toResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public SyncJobDetailResponse get(AuthenticatedUser user, UUID jobId) {
        SyncJob job = jobRepository.findById(jobId)
                .filter(j -> user.id().equals(j.getOwnerUserId()) || user.hasPermission(Permissions.ACCOUNT_READ_ALL))
                .orElseThrow(() -> new NotFoundException("Synchronisation job not found."));
        return new SyncJobDetailResponse(mapper.toResponse(job),
                mapper.toLogResponses(logRepository.findTop500BySyncJobIdOrderByOccurredAtAscIdAsc(jobId)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAccountRemoved(AccountRemovedEvent event) {
        jobRepository.cancelQueuedForAccount(event.accountId(), clock.instant(), SyncStatus.CANCELLED, SyncStatus.QUEUED);
    }

    /** Public accounts: today's snapshot only. Authorized accounts: as far back as the platform allows. */
    private LocalDate[] initialRange(PlatformAccount account) {
        LocalDate today = LocalDate.now(clock.withZone(account.zoneId()));
        if (account.getAccessMode() == AccessMode.PUBLIC) {
            return new LocalDate[] {today, today};
        }
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        long days = policy.backfillFullHistory() ? policy.maxHistory().toDays()
                : Math.min(policy.maxHistory().toDays(), properties.defaultBackfillDays());
        LocalDate end = lastDay(policy, account);
        return new LocalDate[] {end.minusDays(Math.max(days - 1, 0)), end};
    }

    /**
     * True when the collector of an authorized account now reads history its last backfill did not (the policy's
     * backfill version went up), so the next sync re-reads the full range once instead of only recent days.
     */
    private boolean needsBackfill(PlatformAccount account) {
        if (account.getAccessMode() != AccessMode.AUTHORIZED) {
            return false;
        }
        int required = registry.dataPolicy(account.getPlatform()).backfillVersion();
        if (required <= 1) {
            return false;
        }
        String stored = syncStateRepository.findAll(account.getId()).get(AccountSyncStateRepository.BACKFILL_VERSION);
        int done;
        try {
            done = stored == null ? 1 : Integer.parseInt(stored);
        } catch (NumberFormatException e) {
            done = 1;
        }
        return done < required;
    }

    /**
     * The last day sync ranges cover (see {@link PlatformDataPolicy#lastRequestDay}): YouTube the newest date anywhere,
     * other platforms today or yesterday in the account's reporting zone.
     */
    private LocalDate lastDay(PlatformDataPolicy policy, PlatformAccount account) {
        return policy.lastRequestDay(account.zoneId(), clock.instant());
    }

    /**
     * The days an incremental run asks for: from the earlier of (the day after the newest stored reporting date) and
     * (the last {@code analytics-revision-days} days, which platforms may still revise) to the last day (today or
     * yesterday, see {@link #lastDay}). Anchoring on the stored reporting date, not on the time of the last run, means
     * days the platform has not published yet are asked for again by every run until they arrive, however late. Gaps
     * longer than {@code max-pending-days} are left to a backfill. Without stored daily values the run starts where
     * the last successful run ended (or reads the initial range).
     */
    LocalDate[] incrementalRange(PlatformAccount account) {
        LocalDate today = LocalDate.now(clock.withZone(account.zoneId()));
        if (account.getAccessMode() == AccessMode.PUBLIC) {
            return new LocalDate[] {today, today};
        }
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        LocalDate end = lastDay(policy, account);
        LocalDate earliestAllowed = end.minusDays(Math.max(policy.maxHistory().toDays() - 1, 0));
        // The last analytics-revision-days days up to the run's last day that has begun in the reporting zone (7: Nov
        // 11–17 for a run on Nov 17 in Los Angeles, also when it asks up to Nov 18, which has not begun there).
        LocalDate anchor = end.isAfter(today) ? today : end;
        LocalDate revisions = anchor.minusDays(Math.max(properties.analyticsRevisionDays(), policy.settlingDays()) - 1L);
        LocalDate stored = account.getDataAvailableThrough();
        LocalDate from;
        if (stored != null) {
            LocalDate pending = stored.plusDays(1);
            from = pending.isBefore(revisions) ? pending : revisions;
            LocalDate oldestPending = end.minusDays(Math.max(properties.maxPendingDays() - 1L, 0));
            if (from.isBefore(oldestPending)) {
                from = oldestPending;
            }
        } else {
            from = jobRepository.latestSuccessfulRangeEnd(account.getId(), SUCCESSFUL,
                            List.of(SyncJobType.ACCOUNT_METRICS, SyncJobType.BACKFILL))
                    .map(w -> {
                        LocalDate settled = w.minusDays(policy.settlingDays());
                        return settled.isBefore(revisions) ? settled : revisions;
                    })
                    .orElse(initialRange(account)[0]);
        }
        if (from.isBefore(earliestAllowed)) {
            from = earliestAllowed;
        }
        if (from.isAfter(end)) {
            from = end;
        }
        return new LocalDate[] {from, end};
    }

    @Override
    @Transactional(readOnly = true)
    public AccountSyncStatusResponse status(PlatformAccount account, ConnectionResponse connection) {
        Instant now = clock.instant();
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        String platform = account.getPlatform().displayName();
        List<SyncJob> activeJobs = jobRepository.findByPlatformAccountIdAndStatusInOrderByCreatedAtDesc(account.getId(),
                ACTIVE);
        Optional<SyncJob> analyticsJob = activeJobs.stream().filter(j -> !j.getJobType().statisticsTrack()).findFirst();
        Optional<SyncJob> statisticsJob = activeJobs.stream().filter(j -> j.getJobType().statisticsTrack()).findFirst();
        // The analytics job is the one worth showing when both run (it takes longer and changes the analytics).
        Optional<SyncJob> active = analyticsJob.isPresent() ? analyticsJob : statisticsJob;
        Optional<SyncJob> last = jobRepository.findFirstByPlatformAccountIdAndStatusInOrderByCreatedAtDesc(account.getId(),
                EnumSet.of(SyncStatus.SUCCEEDED, SyncStatus.PARTIAL, SyncStatus.FAILED));
        boolean daily = account.getAccessMode() == AccessMode.AUTHORIZED;
        boolean running = active.isPresent();
        boolean analyticsRunning = analyticsJob.isPresent();
        boolean statisticsRunning = statisticsJob.isPresent();
        boolean separate = schedule.separateStatistics(account);
        // Each data category with its own newest day; the first one (daily channel analytics) speaks for the account.
        List<DataCategoryAvailabilityResponse> categories = daily ? dataAvailabilityService.availability(account)
                : List.of();
        DataCategoryAvailabilityResponse primary = categories.isEmpty() ? null : categories.getFirst();
        LocalDate expected = primary == null ? null : primary.expectedDate();
        LocalDate through = account.getDataAvailableThrough();
        Instant nextFull = analyticsRunning ? null : schedule.nextFullSync(account);
        Instant nextStatistics = statisticsRunning ? null : schedule.nextStatistics(account);
        Instant next = nextStatistics != null && (nextFull == null || nextStatistics.isBefore(nextFull))
                ? nextStatistics : nextFull;
        AccountSyncStatusResponse.ActiveJob job = active.map(j -> new AccountSyncStatusResponse.ActiveJob(j.getId(),
                j.getJobType(), j.getStatus(), j.getStartedAt(), j.getRecordsWritten(), j.getApiCalls(),
                j.getNextAttemptAt(), waitingFor(j, now))).orElse(null);
        String warning = last.filter(j -> j.getStatus() == SyncStatus.PARTIAL).map(SyncJob::getErrorMessage).orElse(null);

        AccountSyncStatusResponse.StatisticsSync statistics = new AccountSyncStatusResponse.StatisticsSync(
                account.getStatisticsSyncedAt(), account.getStatisticsAttemptedAt(), account.getStatisticsError(),
                separate, nextStatistics);
        AccountSyncStatusResponse.StatisticsSync contentStatistics = schedule.separateContentStatistics(account)
                ? new AccountSyncStatusResponse.StatisticsSync(account.getContentStatisticsSyncedAt(),
                        account.getContentStatisticsAttemptedAt(), account.getContentStatisticsError(), true,
                        statisticsRunning ? null
                                : Optional.ofNullable(schedule.nextContentStatistics(account)).orElse(now))
                : null;
        AccountSyncStatusResponse.AnalyticsSync analytics = null;
        LocalDate pendingFrom = null;
        LocalDate pendingTo = null;
        if (daily) {
            LocalDate end = lastDay(policy, account);
            if (through != null && through.isBefore(end)) {
                pendingFrom = through.plusDays(1);
                pendingTo = end;
            }
            analytics = new AccountSyncStatusResponse.AnalyticsSync(account.getAnalyticsSyncedAt(),
                    account.getLatestReportedDate(), through, pendingFrom, pendingTo,
                    pendingDays(pendingFrom, pendingTo, account.zoneId(), now), expected,
                    account.getReportingTimezone(), account.getAnalyticsError(), nextFull);
        }

        // A refresh is late when two of its intervals have passed (plus the planner's margin).
        Duration statisticsEvery = separate ? properties.statisticsInterval() : properties.accountMetricsInterval();
        Duration analyticsEvery = separate ? properties.analyticsInterval() : properties.accountMetricsInterval();
        Duration margin = Duration.ofMinutes(10);
        Instant statisticsAt = account.getStatisticsSyncedAt() != null ? account.getStatisticsSyncedAt()
                : account.getLastSuccessfulSyncAt();
        boolean statisticsLate = statisticsAt == null
                || statisticsAt.isBefore(now.minus(statisticsEvery.multipliedBy(2)).minus(margin));
        boolean analyticsLate = daily && account.getAnalyticsSyncedAt() != null
                && account.getAnalyticsSyncedAt().isBefore(now.minus(analyticsEvery.multipliedBy(2)).minus(margin));

        SyncState state;
        String reason;
        if (authorizationLost(account, connection, now)) {
            state = SyncState.AUTHORIZATION_EXPIRED;
            reason = "The " + platform + " sign-in ended or lost a permission. Reconnect to resume syncing.";
        } else if (analyticsRunning && analyticsJob.get().getJobType() == SyncJobType.BACKFILL) {
            state = SyncState.IMPORTING;
            reason = "Importing the history from " + platform + ". Numbers are incomplete until it finishes.";
        } else if (analyticsRunning) {
            state = SyncState.SYNCING;
            String analyticsPart = analyticsJob.get().getJobType() == SyncJobType.HISTORY_REFRESH
                    ? "Reading older daily analytics from " + platform + " again, so revised values replace the stored ones"
                    : daily ? "Asking " + platform + " for new daily analytics"
                    : "Syncing the latest data from " + platform;
            reason = statisticsRunning ? analyticsPart + " while the current statistics are refreshed." : analyticsPart + ".";
        } else if (statisticsRunning && statisticsJob.get().getJobType() == SyncJobType.CONTENT_METRICS) {
            state = SyncState.SYNCING;
            reason = "Refreshing the current statistics of the channel and its videos from " + platform + ".";
        } else if (statisticsRunning) {
            state = SyncState.SYNCING;
            reason = "Refreshing the current statistics from " + platform + ".";
        } else if (account.getStatus() == AccountStatus.SYNC_FAILING) {
            state = SyncState.SYNC_FAILED;
            reason = account.getStatusReason() != null ? account.getStatusReason()
                    : "The last sync failed. It is retried automatically.";
        } else if (account.getLastSuccessfulSyncAt() == null) {
            state = SyncState.CONNECTED;
            reason = "Waiting for the first sync.";
        } else if (statisticsLate) {
            state = SyncState.DATA_DELAYED;
            reason = "The dashboard has not synced the current statistics since its last successful refresh"
                    + (account.getStatisticsError() != null ? " (" + account.getStatisticsError() + ")" : "")
                    + ". It retries automatically; Sync now runs it at once.";
        } else if (analyticsLate) {
            state = SyncState.DATA_DELAYED;
            reason = "The dashboard has not synced the daily analytics since its last successful run. It retries "
                    + "automatically; Sync now runs it at once.";
        } else if (primary != null && primary.state() == DataAvailabilityState.DELAYED) {
            state = SyncState.DATA_DELAYED;
            reason = platform + " has released daily analytics up to " + through + " only; by its usual delay ("
                    + lagText(primary) + ") it would have " + expected + " by now. The days after " + through
                    + " are asked for again automatically.";
        } else {
            state = SyncState.UP_TO_DATE;
            String pendingText = pendingFrom == null ? "."
                    : "; " + pendingFrom + (pendingFrom.equals(pendingTo) ? "" : " to " + pendingTo)
                            + " will be added automatically when " + platform + " releases them.";
            reason = !daily || through == null ? "The current statistics are up to date."
                    : "The current statistics are up to date. " + platform + " has released daily analytics up to "
                            + through + (primary != null && primary.typicalLagHours() != null
                                    ? ", as usual (it has been releasing a day's analytics " + lagText(primary) + ")"
                                    : " (how late it releases them is still being measured: " + (primary == null ? 0
                                            : primary.lagSamples()) + " of " + (primary == null ? 0
                                                    : primary.minimumLagSamples()) + " days observed)")
                            + pendingText;
        }
        return new AccountSyncStatusResponse(state, reason, account.getLastSuccessfulSyncAt(), account.getLastSyncAt(),
                daily ? through : null, expected, next, job, warning, statistics, analytics, contentStatistics,
                categories);
    }

    /** At most this many pending days are listed one by one (the newest ones). */
    static final int MAX_LISTED_PENDING_DAYS = 31;

    /** Each pending day with its state on the platform's clock (see {@link AccountSyncStatusResponse.PendingDay}). */
    static List<AccountSyncStatusResponse.PendingDay> pendingDays(LocalDate from, LocalDate to, java.time.ZoneId zone,
            Instant now) {
        if (from == null || to == null || from.isAfter(to)) {
            return List.of();
        }
        LocalDate first = to.minusDays(MAX_LISTED_PENDING_DAYS - 1L);
        List<AccountSyncStatusResponse.PendingDay> days = new java.util.ArrayList<>();
        for (LocalDate day = from.isBefore(first) ? first : from; !day.isAfter(to); day = day.plusDays(1)) {
            Instant starts = day.atStartOfDay(zone).toInstant();
            Instant ends = day.plusDays(1).atStartOfDay(zone).toInstant();
            com.dashboard.platform.synchronization.dto.PendingDayState state = now.isBefore(starts)
                    ? com.dashboard.platform.synchronization.dto.PendingDayState.NOT_STARTED
                    : now.isBefore(ends) ? com.dashboard.platform.synchronization.dto.PendingDayState.IN_PROGRESS
                    : com.dashboard.platform.synchronization.dto.PendingDayState.NOT_RELEASED;
            days.add(new AccountSyncStatusResponse.PendingDay(day, state, starts, ends));
        }
        return List.copyOf(days);
    }

    /** "about 41 hours after it ends (measured on 12 days)". */
    private static String lagText(DataCategoryAvailabilityResponse category) {
        return "about " + Math.round(category.typicalLagHours()) + " hours after it ends (measured on "
                + category.lagSamples() + " days)";
    }

    /** Events after which the engine re-queues a job for later (see PlatformDataCollectionServiceImpl#requeue). */
    private static final List<String> WAITING_EVENTS = List.of("RATE_LIMITED", "QUOTA_EXHAUSTED");

    /** Why a queued job waits past now: the event of its last re-queue for a limit, or null. */
    private String waitingFor(SyncJob job, Instant now) {
        if (job.getStatus() != SyncStatus.QUEUED || job.getNextAttemptAt() == null || !job.getNextAttemptAt().isAfter(now)) {
            return null;
        }
        return logRepository.findFirstBySyncJobIdAndEventInOrderByOccurredAtDescIdDesc(job.getId(), WAITING_EVENTS)
                .map(SyncLog::getEvent).orElse(null);
    }

    private static boolean authorizationLost(PlatformAccount account, ConnectionResponse connection, Instant now) {
        if (account.getStatus() == AccountStatus.NEEDS_REAUTH || account.getStatus() == AccountStatus.PERMISSION_MISSING) {
            return true;
        }
        if (account.getAccessMode() != AccessMode.AUTHORIZED || connection == null) {
            return false;
        }
        return connection.status() != com.dashboard.platform.platform.entity.ConnectionStatus.ACTIVE
                || (connection.authorizationExpiresAt() != null && connection.authorizationExpiresAt().isBefore(now));
    }

    /** The account's queued or running analytics-track job (manual syncs and imports). */
    private Optional<SyncJob> activeJob(UUID accountId) {
        return jobRepository.findByPlatformAccountIdAndStatusInOrderByCreatedAtDesc(accountId, ACTIVE).stream()
                .filter(j -> !j.getJobType().statisticsTrack()).findFirst();
    }
}
