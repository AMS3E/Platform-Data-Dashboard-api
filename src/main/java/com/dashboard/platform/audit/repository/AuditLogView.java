package com.dashboard.platform.audit.repository;

import com.dashboard.platform.audit.entity.AuditLog;

/** Query projection: an audit entry plus the actor's current display name (null for system actors). */
public record AuditLogView(AuditLog log, String actorDisplayName) {
}
