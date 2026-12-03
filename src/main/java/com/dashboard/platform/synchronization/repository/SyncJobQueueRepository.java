package com.dashboard.platform.synchronization.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Queue operations implemented with PostgreSQL-specific SQL: duplicate-safe enqueue (ON CONFLICT on the partial
 * unique "active job" index) and competing-consumer claiming (FOR UPDATE SKIP LOCKED with a lease).
 */
public interface SyncJobQueueRepository {

    /** Enqueues an account job unless one of the same type is already queued/running. */
    /**
     * Enqueues an account job unless the account already has a queued or running job in the same track (statistics:
     * channel and video statistics; analytics: everything else); returns the new job's id.
     */
    Optional<UUID> enqueueAccountJob(UUID ownerUserId, UUID accountId, UUID connectionId, short platformId,
            String jobType, String trigger, int priority, UUID requestedBy, LocalDate rangeStart, LocalDate rangeEnd,
            int maxAttempts);

    /** Enqueues a connection-level job (e.g. token validation) unless one is already queued/running. */
    Optional<UUID> enqueueConnectionJob(UUID ownerUserId, UUID connectionId, short platformId, String jobType,
            String trigger, int maxAttempts);

    /** Atomically claims up to {@code limit} due jobs for this worker. */
    List<UUID> claimDue(String workerId, Instant now, Instant leaseUntil, int limit);

    /** Returns RUNNING jobs whose lease expired (crashed worker) to the queue. */
    int requeueExpiredLeases(Instant now);

    /** Extends the leases of jobs this worker is still running (a heartbeat), so they are never taken for crashed. */
    int extendLeases(java.util.Collection<UUID> jobIds, String workerId, Instant leaseUntil);
}
