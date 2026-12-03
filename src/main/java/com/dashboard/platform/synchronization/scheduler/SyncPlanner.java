package com.dashboard.platform.synchronization.scheduler;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.repository.PlatformConnectionRepository;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import com.dashboard.platform.synchronization.support.SyncSchedule;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Queues scheduled incremental syncs and periodic authorization re-checks. Enqueueing is idempotent (partial
 * unique index), so running the planner on several instances is safe.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SyncPlanner {

    private final PlatformAccountRepository accountRepository;
    private final PlatformConnectionRepository connectionRepository;
    private final PlatformSyncService syncService;
    private final PlatformIntegrationRegistry registry;
    private final SyncSchedule schedule;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${pdd.sync.planner-interval:PT5M}", initialDelayString = "PT30S")
    public void plan() {
        int queued = planAccountSyncs() + planTokenValidations();
        if (queued > 0) {
            log.info("Planner queued {} sync job(s)", queued);
        }
    }

    /**
     * Queues, per account and track, the scheduled job it is due for: a full sync (daily analytics and content
     * analytics; see {@link SyncSchedule#fullSyncInterval}) or, between full syncs, a history refresh of older daily
     * analytics ({@link SyncSchedule#historyRefreshDue}) in the analytics track, and in the statistics track a
     * refresh of the channel and its videos when that is due, otherwise of the channel's statistics alone. The tracks
     * are independent: an account has at most one queued or running job per track.
     */
    public int planAccountSyncs() {
        Instant now = clock.instant();
        int queued = 0;
        for (PlatformAccount account : accountRepository.findSyncCandidates(
                EnumSet.of(AccountStatus.ACTIVE, AccountStatus.SYNC_FAILING))) {
            if (!registry.isImplemented(account.getPlatform())) {
                continue;
            }
            if (schedule.fullSyncDue(account, now)) {
                if (syncService.queueScheduled(account).isPresent()) {
                    queued++;
                }
            } else if (schedule.historyRefreshDue(account, now)
                    && syncService.queueHistoryRefresh(account).isPresent()) {
                // Only between full syncs: the analytics track holds one job at a time.
                queued++;
            }
            if (schedule.contentStatisticsDue(account, now)) {
                // Also refreshes the channel statistics, so it comes before the statistics-only refresh.
                if (syncService.queueContentStatistics(account, SyncTrigger.SCHEDULED, null).isPresent()) {
                    queued++;
                }
            } else if (schedule.statisticsDue(account, now)
                    && syncService.queueStatistics(account, SyncTrigger.SCHEDULED, null).isPresent()) {
                queued++;
            }
        }
        return queued;
    }

    public int planTokenValidations() {
        int queued = 0;
        for (PlatformCode platform : PlatformCode.values()) {
            Optional<Duration> recheck = registry.dataPolicy(platform).authorizationRecheck();
            if (recheck.isEmpty() || !registry.isImplemented(platform)) {
                continue;
            }
            Instant due = clock.instant().minus(recheck.get());
            for (PlatformConnection connection : connectionRepository.findByPlatformAndStatusIn(platform,
                    EnumSet.of(ConnectionStatus.ACTIVE, ConnectionStatus.INSUFFICIENT_SCOPE))) {
                if (connection.getLastValidatedAt() == null || connection.getLastValidatedAt().isBefore(due)) {
                    if (syncService.queueTokenValidation(connection.getOwnerUserId(), connection.getId(), platform)
                            .isPresent()) {
                        queued++;
                    }
                }
            }
        }
        return queued;
    }
}
