package com.dashboard.platform.synchronization.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import com.dashboard.platform.synchronization.entity.SyncTrigger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A sync job. {@code rangeStart}/{@code rangeEnd} are the days asked for; {@code reportedFrom}/{@code reportedTo} the
 * first and last day the platform returned daily values for (null when it returned none or the job reads no daily
 * analytics), so "asked for Nov 10–18, YouTube returned Nov 10–15" can be shown.
 */
public record SyncJobResponse(UUID id, UUID accountId, UUID connectionId, PlatformCode platform, SyncJobType jobType,
        SyncTrigger trigger, SyncStatus status, LocalDate rangeStart, LocalDate rangeEnd, LocalDate reportedFrom,
        LocalDate reportedTo, int attempt, int maxAttempts,
        Instant nextAttemptAt, Instant startedAt, Instant finishedAt, int recordsWritten, int apiCalls,
        String errorCode, String errorMessage, Instant createdAt) {
}
