package com.dashboard.platform.platform.service;

import com.dashboard.platform.platform.entity.ConnectionStatus;
import java.util.Set;
import java.util.UUID;

/** Outcome of storing a newly authorized connection. */
public record ConnectionUpsertResult(UUID connectionId, boolean reconnected, ConnectionStatus status,
        Set<String> missingScopes) {
}
