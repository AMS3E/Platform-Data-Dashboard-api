package com.dashboard.platform.platform.repository;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.PlatformConnection;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlatformConnectionRepository extends JpaRepository<PlatformConnection, UUID> {

    Optional<PlatformConnection> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    Optional<PlatformConnection> findFirstByPlatformAndOwnerUserIdAndExternalUserIdAndStatusNot(PlatformCode platform,
            UUID ownerUserId, String externalUserId, ConnectionStatus excluded);

    @Query("""
            select c from PlatformConnection c
            where c.ownerUserId = :owner and c.platform in :platforms and c.status in :statuses
            """)
    Page<PlatformConnection> search(@Param("owner") UUID ownerUserId, @Param("platforms") Collection<PlatformCode> platforms,
            @Param("statuses") Collection<ConnectionStatus> statuses, Pageable pageable);

    List<PlatformConnection> findByOwnerUserIdAndStatusNot(UUID ownerUserId, ConnectionStatus excluded);

    List<PlatformConnection> findByOwnerUserId(UUID ownerUserId);

    List<PlatformConnection> findByOwnerUserIdAndPlatformOrderByConnectedAtAsc(UUID ownerUserId, PlatformCode platform);

    List<PlatformConnection> findByPlatformAndStatusIn(PlatformCode platform, Collection<ConnectionStatus> statuses);

    List<PlatformConnection> findByPlatformAndExternalUserId(PlatformCode platform, String externalUserId);

    /** Per connection: number of active (non-removed) accounts and their latest successful synchronisation. */
    @Query("""
            select a.connectionId, count(a), max(a.lastSuccessfulSyncAt) from PlatformAccount a
            where a.connectionId in :ids and a.removedAt is null group by a.connectionId
            """)
    List<Object[]> summarizeAccountsByConnection(@Param("ids") Collection<UUID> connectionIds);
}
