package com.dashboard.platform.oauth.repository;

import com.dashboard.platform.oauth.entity.CredentialKind;
import com.dashboard.platform.oauth.entity.OAuthCredential;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OAuthCredentialRepository extends JpaRepository<OAuthCredential, UUID> {

    Optional<OAuthCredential> findByConnectionIdAndPlatformAccountIdIsNullAndKind(UUID connectionId,
            CredentialKind kind);

    Optional<OAuthCredential> findByConnectionIdAndPlatformAccountIdAndKind(UUID connectionId, UUID platformAccountId,
            CredentialKind kind);

    Optional<OAuthCredential> findFirstByPlatformAccountIdAndKind(UUID platformAccountId, CredentialKind kind);

    /** Rows of (connection id, refresh-token expiry) for the connections' sign-in credentials. */
    @Query("select c.connectionId, c.refreshTokenExpiresAt from OAuthCredential c "
            + "where c.connectionId in :connectionIds and c.platformAccountId is null and c.kind = :kind")
    List<Object[]> findRefreshExpiries(@Param("connectionIds") Collection<UUID> connectionIds,
            @Param("kind") CredentialKind kind);

    @Modifying
    @Query("delete from OAuthCredential c where c.connectionId = :connectionId")
    int deleteByConnectionId(@Param("connectionId") UUID connectionId);

    @Modifying
    @Query("delete from OAuthCredential c where c.platformAccountId = :accountId")
    int deleteByPlatformAccountId(@Param("accountId") UUID accountId);
}
