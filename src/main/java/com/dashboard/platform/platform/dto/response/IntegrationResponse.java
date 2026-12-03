package com.dashboard.platform.platform.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.platform.dto.IntegrationHealth;
import java.time.Instant;

/**
 * One platform card on the Connected Platforms page (counts are scoped to the current user).
 *
 * @param configured             whether the server has OAuth client credentials, i.e. owners can connect
 * @param publicAccessConfigured whether public accounts can be tracked without owner sign-in (YouTube API key)
 * @param setupIssue             why signing in cannot start although the credentials are set (TikTok without an https
 *                               redirect URI), or null
 */
public record IntegrationResponse(PlatformCode platform, String slug, String displayName, String apiVersion,
        boolean enabled, boolean configured, boolean supportsPublicAccess, boolean publicAccessConfigured,
        long connectionCount, long accountCount, IntegrationHealth health, Instant lastSuccessfulSyncAt,
        String setupIssue) {
}
