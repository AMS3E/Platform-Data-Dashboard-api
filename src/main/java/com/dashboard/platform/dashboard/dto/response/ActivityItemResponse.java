package com.dashboard.platform.dashboard.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import java.time.Instant;
import java.util.UUID;

/**
 * One entry of the signed-in user's activity feed (their own actions, platform events on their connections and
 * synchronisation results). Never contains tokens or other users' data.
 *
 * @param type     stable machine-readable kind, e.g. SYNC_SUCCEEDED, CONNECTION_REVOKED
 * @param severity SUCCESS, INFO, WARNING or ERROR
 */
public record ActivityItemResponse(String id, Instant occurredAt, String type, String severity, String title,
        String detail, PlatformCode platform, UUID accountId, UUID connectionId) {
}
