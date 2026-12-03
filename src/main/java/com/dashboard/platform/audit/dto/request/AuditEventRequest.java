package com.dashboard.platform.audit.dto.request;

import com.dashboard.platform.audit.entity.ActorType;
import com.dashboard.platform.audit.entity.AuditOutcome;
import java.util.Map;
import java.util.UUID;

/**
 * Internal command to record an audit entry. {@code details} must never contain secrets.
 */
public record AuditEventRequest(ActorType actorType, UUID actorUserId, String action, String targetType,
        String targetId, AuditOutcome outcome, Map<String, Object> details) {

    public AuditEventRequest {
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static AuditEventRequest byUser(UUID actorUserId, String action, String targetType, Object targetId,
            AuditOutcome outcome, Map<String, Object> details) {
        return new AuditEventRequest(ActorType.USER, actorUserId, action, targetType,
                targetId == null ? null : targetId.toString(), outcome, details);
    }

    public static AuditEventRequest bySystem(String action, String targetType, Object targetId,
            AuditOutcome outcome, Map<String, Object> details) {
        return new AuditEventRequest(ActorType.SYSTEM, null, action, targetType,
                targetId == null ? null : targetId.toString(), outcome, details);
    }
}
