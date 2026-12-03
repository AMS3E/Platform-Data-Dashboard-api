package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.common.domain.PlatformCode;
import java.util.Map;

/** The caller's accounts of one platform: total and counts per status (every status except REMOVED, zero included). */
public record AccountPlatformCountResponse(PlatformCode platform, long total, Map<AccountStatus, Long> byStatus) {
}
