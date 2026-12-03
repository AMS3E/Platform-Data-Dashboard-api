package com.dashboard.platform.common.event;

import com.dashboard.platform.common.domain.PlatformCode;
import java.util.UUID;

/** Published after a user removes an account; listeners cancel its jobs and purge data when requested. */
public record AccountRemovedEvent(UUID accountId, UUID ownerUserId, PlatformCode platform, boolean purgeData) {
}
