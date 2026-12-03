package com.dashboard.platform.account.dto.response;

/** Platform data rules that affect what the UI can show for this account. */
public record DataPolicyResponse(Integer publicDataRetentionDays, boolean derivedMetricsAllowed, Integer maxHistoryDays) {
}
