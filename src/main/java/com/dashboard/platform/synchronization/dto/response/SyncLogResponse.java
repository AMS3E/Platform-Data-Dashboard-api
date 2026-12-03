package com.dashboard.platform.synchronization.dto.response;

import com.dashboard.platform.synchronization.entity.LogLevel;
import java.time.Instant;

public record SyncLogResponse(Instant occurredAt, LogLevel level, String event, String endpoint, Integer httpStatus,
        String platformErrorCode, Integer durationMs, String message) {
}
