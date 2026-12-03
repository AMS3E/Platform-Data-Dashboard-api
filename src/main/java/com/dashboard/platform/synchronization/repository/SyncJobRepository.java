package com.dashboard.platform.synchronization.repository;

import com.dashboard.platform.synchronization.entity.SyncJob;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SyncJobRepository extends JpaRepository<SyncJob, UUID> {

    List<SyncJob> findByOwnerUserIdAndFinishedAtIsNotNullOrderByFinishedAtDesc(UUID ownerUserId, Pageable pageable);

    /** Finished jobs for the activity feed, without the jobs of {@code quietTypes} that ended in {@code quietStatuses}. */
    @Query("""
            select j from SyncJob j
            where j.ownerUserId = :owner and j.finishedAt is not null
              and not (j.jobType in :quietTypes and j.status in :quietStatuses)
            order by j.finishedAt desc
            """)
    List<SyncJob> findActivity(@Param("owner") UUID ownerUserId, @Param("quietTypes") Collection<SyncJobType> quietTypes,
            @Param("quietStatuses") Collection<SyncStatus> quietStatuses, Pageable pageable);

    /**
     * Turns the account's waiting analytics job (a scheduled incremental sync that is queued, not started and not
     * retried yet) into the given analytics job, so a manual sync or a first import is not refused because of it.
     * Statistics jobs are in their own track and never block it, so they are not taken over. Returns 0 when there is
     * no such job.
     */
    default int upgradeWaitingJob(UUID accountId, SyncJobType type, SyncTrigger trigger, short priority,
            UUID requestedBy, java.time.LocalDate rangeStart, java.time.LocalDate rangeEnd, Instant now) {
        if (type.statisticsTrack()) {
            throw new IllegalArgumentException("Only analytics jobs take over a waiting scheduled sync: " + type);
        }
        return upgradeQueued(accountId, SyncJobType.ACCOUNT_METRICS,
                SyncTrigger.SCHEDULED, type, trigger, priority, requestedBy, rangeStart, rangeEnd, now,
                SyncStatus.QUEUED);
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update SyncJob j set j.jobType = :type, j.trigger = :trigger, j.priority = :priority,
                j.requestedByUserId = :requestedBy, j.rangeStart = :rangeStart, j.rangeEnd = :rangeEnd,
                j.updatedAt = :now, j.version = j.version + 1
            where j.platformAccountId = :accountId and j.status = :queued and j.cursor is null and j.attempt = 0
              and j.jobType = :metricsType and j.trigger = :scheduled
            """)
    int upgradeQueued(@Param("accountId") UUID accountId, @Param("metricsType") SyncJobType metricsType,
            @Param("scheduled") SyncTrigger scheduled,
            @Param("type") SyncJobType type, @Param("trigger") SyncTrigger trigger, @Param("priority") short priority,
            @Param("requestedBy") UUID requestedBy, @Param("rangeStart") java.time.LocalDate rangeStart,
            @Param("rangeEnd") java.time.LocalDate rangeEnd, @Param("now") Instant now,
            @Param("queued") SyncStatus queued);

    /**
     * @param filterAccount when false, {@code accountId} is ignored (a non-null placeholder must still be passed)
     */
    @Query("""
            select j from SyncJob j
            where (:allOwners = true or j.ownerUserId = :owner)
              and j.status in :statuses
              and (:filterAccount = false or j.platformAccountId = :accountId)
            """)
    Page<SyncJob> search(@Param("allOwners") boolean allOwners, @Param("owner") UUID ownerUserId,
            @Param("statuses") Collection<SyncStatus> statuses, @Param("filterAccount") boolean filterAccount,
            @Param("accountId") UUID accountId, Pageable pageable);

    boolean existsByPlatformAccountIdAndJobTypeInAndStatusIn(UUID accountId, Collection<SyncJobType> jobTypes,
            Collection<SyncStatus> statuses);

    /** The account's jobs in these states, newest first (at most one per track while they are queued or running). */
    List<SyncJob> findByPlatformAccountIdAndStatusInOrderByCreatedAtDesc(UUID accountId, Collection<SyncStatus> statuses);

    Optional<SyncJob> findFirstByPlatformAccountIdAndJobTypeAndStatusIn(UUID accountId, SyncJobType jobType,
            Collection<SyncStatus> statuses);

    boolean existsByPlatformAccountIdAndStatusIn(UUID accountId, Collection<SyncStatus> statuses);

    Optional<SyncJob> findFirstByPlatformAccountIdAndStatusInOrderByCreatedAtDesc(UUID accountId,
            Collection<SyncStatus> statuses);

    /** End date of the latest successful collection for an account (incremental sync watermark). */
    @Query("""
            select max(j.rangeEnd) from SyncJob j
            where j.platformAccountId = :accountId and j.status in :statuses and j.jobType in :types
            """)
    Optional<java.time.LocalDate> latestSuccessfulRangeEnd(@Param("accountId") UUID accountId,
            @Param("statuses") Collection<SyncStatus> statuses, @Param("types") Collection<SyncJobType> types);

    @Modifying
    @Query("""
            update SyncJob j set j.status = :cancelled, j.finishedAt = :now, j.updatedAt = :now
            where j.platformAccountId = :accountId and j.status = :queued
            """)
    int cancelQueuedForAccount(@Param("accountId") UUID accountId, @Param("now") Instant now,
            @Param("cancelled") SyncStatus cancelled, @Param("queued") SyncStatus queued);
}
