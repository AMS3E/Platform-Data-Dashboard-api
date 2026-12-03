package com.dashboard.platform.integration.facebook.dto.response;

import java.time.Instant;

/** Public deletion status; contains no personal data beyond the confirmation code itself. */
public record DataDeletionStatusResponse(String confirmationCode, String status, Instant requestedAt,
        Instant completedAt) {
}
