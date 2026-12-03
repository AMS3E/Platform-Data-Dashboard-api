package com.dashboard.platform.authentication.dto.response;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record CurrentUserResponse(UUID id, String email, String displayName, Set<String> roles,
        Set<String> permissions, Instant createdAt) {
}
