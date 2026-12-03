package com.dashboard.platform.audit.repository;

import com.dashboard.platform.audit.entity.AuditLog;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.Collection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Append-only repository: deliberately extends {@link Repository} (not JpaRepository) so the application has
 * no update or arbitrary delete operations. Only the retention purge removes old rows.
 */
public interface AuditLogRepository extends Repository<AuditLog, Long> {

    AuditLog save(AuditLog auditLog);

    long count();

    @Query(value = """
            select new com.dashboard.platform.audit.repository.AuditLogView(a, u.displayName)
            from AuditLog a left join User u on u.id = a.actorUserId
            where (:action is null or a.action = :action)
              and (:targetType is null or a.targetType = :targetType)
              and (:targetId is null or a.targetId = :targetId)
              and a.occurredAt >= :since
            order by a.occurredAt desc, a.id desc
            """,
            countQuery = """
            select count(a) from AuditLog a
            where (:action is null or a.action = :action)
              and (:targetType is null or a.targetType = :targetType)
              and (:targetId is null or a.targetId = :targetId)
              and a.occurredAt >= :since
            """)
    Page<AuditLogView> search(@Param("action") String action, @Param("targetType") String targetType,
            @Param("targetId") String targetId, @Param("since") Instant since, Pageable pageable);

    /** The user's own actions plus system/platform events on their connections, accounts and user record. */
    @Query("""
            select a from AuditLog a
            where (a.actorUserId = :userId and a.action in :userActions)
               or (a.targetId in :targetIds and a.action in :targetActions)
            order by a.occurredAt desc, a.id desc
            """)
    List<AuditLog> findActivity(@Param("userId") UUID userId, @Param("userActions") Collection<String> userActions,
            @Param("targetIds") Collection<String> targetIds, @Param("targetActions") Collection<String> targetActions,
            Pageable pageable);

    @Modifying
    @Query("delete from AuditLog a where a.occurredAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
