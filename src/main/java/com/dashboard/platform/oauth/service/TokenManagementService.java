package com.dashboard.platform.oauth.service;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.spi.TokenSet;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Encrypted storage, refresh and revocation of platform tokens. Tokens never leave the backend. */
public interface TokenManagementService {

    void storeConnectionTokens(UUID connectionId, TokenSet tokens);

    void storeAccountToken(UUID connectionId, UUID accountId, TokenSet tokens);

    /**
     * Returns usable connection tokens, refreshing them first when they expire within five minutes.
     *
     * @throws com.dashboard.platform.integration.spi.TokenInvalidException when no usable credential exists
     */
    TokenSet connectionTokens(UUID connectionId, PlatformCode platform);

    /** Account-specific token (Facebook Page) when present, otherwise the connection tokens. */
    TokenSet accountTokens(UUID connectionId, UUID accountId, PlatformCode platform);

    /** Best-effort revocation at the platform, then deletion of every credential of the connection. */
    void revokeAndDelete(UUID connectionId, PlatformCode platform);

    void deleteAccountCredentials(UUID accountId);

    /**
     * When each connection's authorization ends unless the owner consents again: the refresh-token expiry the
     * platform reported (Google in Testing mode: 7 days after consent; TikTok: the refresh-token lifetime).
     * Connections whose platform reports no end date are absent from the map.
     */
    Map<UUID, Instant> authorizationExpiry(Collection<UUID> connectionIds);
}
