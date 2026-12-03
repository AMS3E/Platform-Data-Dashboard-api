package com.dashboard.platform.synchronization.repository;

import com.dashboard.platform.synchronization.entity.SyncLog;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SyncLogRepository extends JpaRepository<SyncLog, Long> {

    List<SyncLog> findTop500BySyncJobIdOrderByOccurredAtAscIdAsc(UUID syncJobId);

    /** The newest of the job's log entries with one of these events (for example why a queued job waits). */
    java.util.Optional<SyncLog> findFirstBySyncJobIdAndEventInOrderByOccurredAtDescIdDesc(UUID syncJobId,
            java.util.Collection<String> events);

    @Modifying
    @Query("delete from SyncLog l where l.occurredAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
