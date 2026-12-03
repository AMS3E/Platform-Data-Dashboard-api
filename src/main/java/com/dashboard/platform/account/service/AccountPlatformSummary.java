package com.dashboard.platform.account.service;

import com.dashboard.platform.common.domain.PlatformCode;
import java.time.Instant;

/** Per-platform account summary for one user (Connected Platforms cards). */
public record AccountPlatformSummary(PlatformCode platform, long accountCount, long needingAttention,
        Instant lastSuccessfulSyncAt) {
}
