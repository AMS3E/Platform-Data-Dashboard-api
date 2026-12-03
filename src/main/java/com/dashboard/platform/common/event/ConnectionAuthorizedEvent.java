package com.dashboard.platform.common.event;

import com.dashboard.platform.common.domain.PlatformCode;
import java.util.UUID;

/**
 * Published when a platform sign-in completed and its tokens were saved: a new connection, or an existing one that
 * was authorized again (reconnect, or signing in again with the same platform account).
 */
public record ConnectionAuthorizedEvent(UUID connectionId, UUID ownerUserId, PlatformCode platform,
        boolean reconnected) {
}
