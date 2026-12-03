package com.dashboard.platform.common.event;

import java.util.UUID;

/**
 * Published when a platform rejects a connection's credentials (expired, revoked or missing permissions).
 *
 * @param revoked         true when access was revoked (not just expired)
 * @param permissionIssue true when the token is valid but lacks a required permission
 */
public record ConnectionAuthorizationLostEvent(UUID connectionId, boolean revoked, boolean permissionIssue,
        String reason) {
}
