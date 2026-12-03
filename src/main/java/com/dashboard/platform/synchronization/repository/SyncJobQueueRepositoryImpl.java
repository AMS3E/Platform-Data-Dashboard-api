package com.dashboard.platform.synchronization.repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class SyncJobQueueRepositoryImpl implements SyncJobQueueRepository {

    private static final String ENQUEUE_ACCOUNT = """
            INSERT INTO sync_jobs (id, owner_user_id, platform_account_id, connection_id, platform_id, job_type, trigger,
                status, priority, requested_by_user_id, range_start, range_end, max_attempts, next_attempt_at,
                created_at, updated_at)
            VALUES (uuidv7(), ?, ?, ?, ?, ?, ?, 'QUEUED', ?, ?, ?, ?, ?, ?, now(), now())
            ON CONFLICT (platform_account_id, sync_track)
                WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NOT NULL
            DO NOTHING
            RETURNING id
            """;

    private static final String ENQUEUE_CONNECTION = """
            INSERT INTO sync_jobs (id, owner_user_id, connection_id, platform_id, job_type, trigger, status, priority,
                max_attempts, next_attempt_at, created_at, updated_at)
            VALUES (uuidv7(), ?, ?, ?, ?, ?, 'QUEUED', 0, ?, ?, now(), now())
            ON CONFLICT (connection_id, job_type)
                WHERE status IN ('QUEUED', 'RUNNING') AND platform_account_id IS NULL AND connection_id IS NOT NULL
            DO NOTHING
            RETURNING id
            """;

    private static final String CLAIM = """
            UPDATE sync_jobs SET status = 'RUNNING', locked_by = ?, locked_until = ?,
                started_at = COALESCE(started_at, ?), updated_at = ?, version = version + 1
            WHERE id IN (
                SELECT id FROM sync_jobs
                WHERE status = 'QUEUED' AND next_attempt_at <= ?
                ORDER BY priority DESC, next_attempt_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED)
            RETURNING id
            """;

    private static final String REQUEUE_EXPIRED = """
            UPDATE sync_jobs SET status = 'QUEUED', locked_by = NULL, locked_until = NULL, next_attempt_at = ?,
                updated_at = ?, version = version + 1
            WHERE status = 'RUNNING' AND locked_until < ?
            """;

    private final JdbcTemplate jdbcTemplate;
    /**
     * The clock claims compare against: a new job is due from this clock's "now", not the database's, which can run a
     * little ahead (Docker on Windows), so a job claimed right after it was queued is never skipped.
     */
    private final Clock clock;

    @Override
    @Transactional
    public Optional<UUID> enqueueAccountJob(UUID ownerUserId, UUID accountId, UUID connectionId, short platformId,
            String jobType, String trigger, int priority, UUID requestedBy, LocalDate rangeStart, LocalDate rangeEnd,
            int maxAttempts) {
        List<UUID> ids = jdbcTemplate.queryForList(ENQUEUE_ACCOUNT, UUID.class, ownerUserId, accountId, connectionId,
                platformId, jobType, trigger, priority, requestedBy,
                rangeStart == null ? null : Date.valueOf(rangeStart), rangeEnd == null ? null : Date.valueOf(rangeEnd),
                maxAttempts, Timestamp.from(clock.instant()));
        return ids.stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<UUID> enqueueConnectionJob(UUID ownerUserId, UUID connectionId, short platformId, String jobType,
            String trigger, int maxAttempts) {
        List<UUID> ids = jdbcTemplate.queryForList(ENQUEUE_CONNECTION, UUID.class, ownerUserId, connectionId,
                platformId, jobType, trigger, maxAttempts, Timestamp.from(clock.instant()));
        return ids.stream().findFirst();
    }

    @Override
    @Transactional
    public List<UUID> claimDue(String workerId, Instant now, Instant leaseUntil, int limit) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.queryForList(CLAIM, UUID.class, workerId, Timestamp.from(leaseUntil), ts, ts, ts, limit);
    }

    @Override
    @Transactional
    public int requeueExpiredLeases(Instant now) {
        Timestamp ts = Timestamp.from(now);
        return jdbcTemplate.update(REQUEUE_EXPIRED, ts, ts, ts);
    }

    @Override
    @Transactional
    public int extendLeases(java.util.Collection<UUID> jobIds, String workerId, Instant leaseUntil) {
        if (jobIds == null || jobIds.isEmpty()) {
            return 0;
        }
        UUID[] ids = jobIds.toArray(UUID[]::new);
        Integer changed = jdbcTemplate.execute((java.sql.Connection connection) -> {
            try (java.sql.PreparedStatement ps = connection.prepareStatement("""
                    UPDATE sync_jobs SET locked_until = ?
                    WHERE id = ANY (?) AND locked_by = ? AND status = 'RUNNING'
                    """)) {
                ps.setTimestamp(1, Timestamp.from(leaseUntil));
                ps.setArray(2, connection.createArrayOf("uuid", ids));
                ps.setString(3, workerId);
                return ps.executeUpdate();
            }
        });
        return changed == null ? 0 : changed;
    }
}
