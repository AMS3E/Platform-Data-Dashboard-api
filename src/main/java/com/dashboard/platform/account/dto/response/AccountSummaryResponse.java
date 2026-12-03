package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.account.entity.AccountStatus;
import java.util.List;
import java.util.Map;

/**
 * Counts of the caller's accounts for the Accounts overview, from one grouped query. Removed accounts are not counted.
 *
 * @param total     all of the caller's accounts
 * @param byStatus  every status except REMOVED, zero included, in a fixed order
 * @param platforms one entry per platform, platforms without accounts included (total 0)
 */
public record AccountSummaryResponse(long total, Map<AccountStatus, Long> byStatus,
        List<AccountPlatformCountResponse> platforms) {
}
