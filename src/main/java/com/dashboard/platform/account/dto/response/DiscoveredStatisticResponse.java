package com.dashboard.platform.account.dto.response;

/** A count reported by the platform when the account was discovered (for example a channel's subscribers). */
public record DiscoveredStatisticResponse(String code, String label, long value) {
}
