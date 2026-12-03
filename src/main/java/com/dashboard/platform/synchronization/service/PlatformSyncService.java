package com.dashboard.platform.synchronization.service;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.security.AuthenticatedUser;
import com.dashboard.platform.synchronization.dto.request.SyncJobSearchRequest;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import com.dashboard.platform.synchronization.dto.response.BulkSyncResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobDetailResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobResponse;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** Queues synchronisation jobs (duplicate-safe) and exposes owner-scoped sync history. */
public interface PlatformSyncService {

    /** Queues the initial historical collection for a newly added account; returns the (existing) job id. */
    UUID queueInitialSync(UUID ownerUserId, UUID accountId, PlatformCode platform);

    /**
     * Manual "Sync now": current statistics, daily analytics and content. A waiting statistics refresh or scheduled
     * sync is turned into it; fails with 409 sync-already-running when another job is running or waiting.
     */
    SyncJobResponse triggerManual(UUID ownerUserId, UUID accountId);

    /** Manual sync of every account added through one of the caller's connections (404 if not the caller's). */
    BulkSyncResponse triggerManualForConnection(UUID ownerUserId, UUID connectionId);

    /**
     * Manual sync of the caller's accounts, optionally limited to some platforms (empty = all) and to some account ids
     * (null or empty = all; ids that are not the caller's active accounts are ignored).
     */
    BulkSyncResponse triggerManualForOwner(UUID ownerUserId, Set<PlatformCode> platforms, Set<UUID> accountIds);

    /** Scheduled incremental sync; returns empty when a job is already active. */
    Optional<UUID> queueScheduled(PlatformAccount account);

    /**
     * Scheduled history refresh (analytics track): the last {@code history-refresh-days} days of daily analytics up to
     * the run's last day, read again so revised values replace the stored ones; empty when an analytics job is active.
     */
    Optional<UUID> queueHistoryRefresh(PlatformAccount account);

    /**
     * Current-statistics refresh for platforms that read statistics separately (YouTube); empty when the platform
     * does not, or a job is already active.
     */
    Optional<UUID> queueStatistics(PlatformAccount account, SyncTrigger trigger, UUID requestedBy);

    /**
     * Refresh of the current statistics of the channel and its content (video views, likes, comments, details) for
     * platforms that read them separately (YouTube); empty when the platform does not, or a job is already active.
     */
    Optional<UUID> queueContentStatistics(PlatformAccount account, SyncTrigger trigger, UUID requestedBy);

    /**
     * Manual refresh of the current statistics of one account and its content, without its analytics: 409
     * sync-already-running when a job is active, 409 platform-token-expired when it needs re-authorization, 400
     * statistics-not-separate when the platform reads its statistics with its analytics.
     */
    SyncJobResponse triggerContentStatistics(UUID ownerUserId, UUID accountId);

    /**
     * Refreshes the current statistics of the caller's accounts (optionally some platforms) whose statistics are older
     * than {@code pdd.sync.statistics-min-age}; called when the dashboard opens. Nothing is fetched during the request:
     * jobs are queued for the worker.
     */
    BulkSyncResponse refreshStatistics(UUID ownerUserId, Set<PlatformCode> platforms);

    Optional<UUID> queueTokenValidation(UUID ownerUserId, UUID connectionId, PlatformCode platform);

    /** How current the account's data is (connection is the account's sign-in, null for public accounts). */
    AccountSyncStatusResponse status(PlatformAccount account, ConnectionResponse connection);

    PageResponse<SyncJobResponse> list(AuthenticatedUser user, SyncJobSearchRequest request, Pageable pageable);

    SyncJobDetailResponse get(AuthenticatedUser user, UUID jobId);
}
