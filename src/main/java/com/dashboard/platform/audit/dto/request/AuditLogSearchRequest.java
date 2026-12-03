package com.dashboard.platform.audit.dto.request;

import jakarta.validation.constraints.Size;
import java.time.Instant;

public record AuditLogSearchRequest(
        @Size(max = 64) String action,
        @Size(max = 32) String targetType,
        @Size(max = 64) String targetId,
        Instant since) {
}
