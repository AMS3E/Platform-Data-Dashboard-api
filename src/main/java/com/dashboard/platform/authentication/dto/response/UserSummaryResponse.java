package com.dashboard.platform.authentication.dto.response;

import com.dashboard.platform.authentication.entity.UserStatus;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

public record UserSummaryResponse(UUID id, String email, String displayName, UserStatus status,
        Set<String> roles, boolean locked, Instant lastLoginAt, Instant createdAt) {
}
