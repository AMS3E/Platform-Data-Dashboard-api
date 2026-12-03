package com.dashboard.platform.common.event;

import com.dashboard.platform.common.domain.PlatformCode;
import java.util.UUID;

/** Published after a user disconnects a platform connection (credentials already deleted). */
public record ConnectionDisconnectedEvent(UUID connectionId, UUID ownerUserId, PlatformCode platform,
        boolean purgeAuthorizedData) {
}
