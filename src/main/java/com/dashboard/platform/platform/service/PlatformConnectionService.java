package com.dashboard.platform.platform.service;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.platform.dto.request.ConnectionSearchRequest;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.entity.PlatformConnection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** Platform connections owned by dashboard users. Non-owned connections are reported as not found. */
public interface PlatformConnectionService {

    PageResponse<ConnectionResponse> list(UUID ownerUserId, ConnectionSearchRequest request, Pageable pageable);

    ConnectionResponse get(UUID ownerUserId, UUID connectionId);

    PlatformConnection requireOwned(UUID ownerUserId, UUID connectionId);

    PlatformConnection requireById(UUID connectionId);

    /** Every connection (any status) the user has for one platform, oldest first. */
    List<PlatformConnection> listOwned(UUID ownerUserId, PlatformCode platform);

    /** Creates a connection or updates the existing one for the same platform identity (reconnect). */
    ConnectionUpsertResult upsertAuthorized(PlatformCode platform, UUID ownerUserId, TokenSet tokens,
            Set<String> requiredScopes);

    /** Revokes at the platform, deletes credentials, marks the connection DISCONNECTED and notifies listeners. */
    void disconnect(UUID ownerUserId, UUID connectionId);

    /**
     * Disconnect initiated by the platform (Meta deauthorize / data deletion callback). With {@code purgeData} the
     * data collected through these connections is deleted too, including connections disconnected earlier.
     *
     * @return number of connections affected
     */
    int disconnectByPlatformIdentity(PlatformCode platform, String externalUserId, boolean purgeData);

    /**
     * The platform reports that the account withdrew this app's access (TikTok {@code authorization.removed}): each
     * connection of that platform identity becomes REVOKED and its accounts NEEDS_REAUTH, with the reason; the
     * collected data is kept and a Reconnect restores the connection. Connections already disconnected or revoked
     * are left as they are, so repeated deliveries change nothing.
     *
     * @return number of connections affected
     */
    int markRevokedByPlatform(PlatformCode platform, String externalUserId, String reason);

    void markValidated(UUID connectionId);
}
