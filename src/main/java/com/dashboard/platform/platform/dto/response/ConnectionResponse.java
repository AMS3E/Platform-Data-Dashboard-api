package com.dashboard.platform.platform.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * One platform sign-in (for example one Google account) and the accounts added through it.
 *
 * @param lastSuccessfulSyncAt latest successful synchronisation of any account added through this connection
 * @param authorizationExpiresAt when the platform ends this sign-in unless the owner consents again (Google in
 *     Testing mode: 7 days after consent); null when the platform reports no end date
 */
public record ConnectionResponse(UUID id, PlatformCode platform, String externalUserName, ConnectionStatus status,
        String statusReason, Set<String> grantedScopes, Set<String> missingScopes, Instant connectedAt,
        Instant lastValidatedAt, long accountCount, Instant lastSuccessfulSyncAt, Instant authorizationExpiresAt) {
}
