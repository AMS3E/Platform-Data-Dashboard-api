package com.dashboard.platform.account.repository;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.common.domain.PlatformCode;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlatformAccountRepository extends JpaRepository<PlatformAccount, UUID> {

    Optional<PlatformAccount> findByIdAndOwnerUserIdAndRemovedAtIsNull(UUID id, UUID ownerUserId);

    Optional<PlatformAccount> findByIdAndRemovedAtIsNull(UUID id);

    Optional<PlatformAccount> findByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNull(UUID ownerUserId,
            PlatformCode platform, String externalAccountId);

    List<PlatformAccount> findByOwnerUserIdAndPlatformAndRemovedAtIsNull(UUID ownerUserId, PlatformCode platform);

    /** The owner's most recently removed record of this account (its stored history is kept unless purged). */
    Optional<PlatformAccount> findFirstByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNotNullOrderByRemovedAtDesc(
            UUID ownerUserId, PlatformCode platform, String externalAccountId);

    List<PlatformAccount> findByConnectionIdAndRemovedAtIsNull(UUID connectionId);

    /** Including removed accounts (activity history still names them). */
    List<PlatformAccount> findByOwnerUserId(UUID ownerUserId);


    List<PlatformAccount> findByConnectionId(UUID connectionId);

    /**
     * @param ownerUserId   null means all owners (administrator metadata view)
     * @param anyConnection true to ignore {@code connectionIds} (which must still be non-empty)
     * @param anyId         true to ignore {@code ids} (which must still be non-empty)
     * @param pattern       lower-case LIKE pattern or null
     */
    @Query("""
            select a from PlatformAccount a
            where a.removedAt is null
              and (:allOwners = true or a.ownerUserId = :owner)
              and a.platform in :platforms and a.status in :statuses
              and (:anyConnection = true or a.connectionId in :connectionIds)
              and (:anyId = true or a.id in :ids)
              and (:pattern is null or lower(a.displayName) like :pattern
                   or lower(a.externalAccountId) like :pattern or lower(coalesce(a.handle, '')) like :pattern)
            """)
    Page<PlatformAccount> search(@Param("allOwners") boolean allOwners, @Param("owner") UUID ownerUserId,
            @Param("platforms") Collection<PlatformCode> platforms, @Param("statuses") Collection<AccountStatus> statuses,
            @Param("anyConnection") boolean anyConnection, @Param("connectionIds") Collection<UUID> connectionIds,
            @Param("anyId") boolean anyId, @Param("ids") Collection<UUID> ids,
            @Param("pattern") String pattern, Pageable pageable);

    @Query("""
            select a from PlatformAccount a
            where a.removedAt is null and a.ownerUserId = :owner and a.platform in :platforms
            order by a.platform, a.displayName
            """)
    List<PlatformAccount> findOwnedActive(@Param("owner") UUID ownerUserId,
            @Param("platforms") Collection<PlatformCode> platforms);

    /** The owner's accounts among these ids (removed ones excluded); ids of other owners are simply not returned. */
    @Query("""
            select a from PlatformAccount a
            where a.removedAt is null and a.ownerUserId = :owner and a.id in :ids
            order by a.platform, a.displayName
            """)
    List<PlatformAccount> findOwnedActiveByIds(@Param("owner") UUID ownerUserId, @Param("ids") Collection<UUID> ids);

    /** Counts of the owner's accounts per platform and status (removed accounts excluded). */
    @Query("""
            select new com.dashboard.platform.account.repository.PlatformStatusCount(a.platform, a.status, count(a))
            from PlatformAccount a
            where a.removedAt is null and a.ownerUserId = :owner
            group by a.platform, a.status
            """)
    List<PlatformStatusCount> countByPlatformAndStatus(@Param("owner") UUID ownerUserId);

    /** Accounts eligible for scheduled synchronisation. */
    @Query("""
            select a from PlatformAccount a
            where a.removedAt is null and a.status in :statuses
            """)
    List<PlatformAccount> findSyncCandidates(@Param("statuses") Collection<AccountStatus> statuses);

    @Modifying
    @Query("""
            update PlatformAccount a set a.status = :status, a.statusReason = :reason, a.updatedAt = :now
            where a.connectionId = :connectionId and a.removedAt is null
            """)
    int updateStatusForConnection(@Param("connectionId") UUID connectionId, @Param("status") AccountStatus status,
            @Param("reason") String reason, @Param("now") Instant now);
}
