package com.dashboard.platform.audit.dto.response;

import com.dashboard.platform.audit.entity.ActorType;
import com.dashboard.platform.audit.entity.AuditOutcome;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditLogResponse(long id, Instant occurredAt, ActorType actorType, UUID actorUserId,
        String actorDisplayName, String action, String targetType, String targetId, AuditOutcome outcome,
        Map<String, Object> details) {
}
