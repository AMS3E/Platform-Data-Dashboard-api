package com.dashboard.platform.account.dto.request;

import com.dashboard.platform.common.domain.PlatformCode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Track a public channel without owner authorization (supported for YouTube only). */
public record PublicAccountRequest(
        @NotNull PlatformCode platform,
        @NotBlank @Size(min = 2, max = 255) String handleOrId) {
}
