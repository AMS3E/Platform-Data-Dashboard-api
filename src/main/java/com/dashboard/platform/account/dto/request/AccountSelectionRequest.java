package com.dashboard.platform.account.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.Set;

public record AccountSelectionRequest(
        @NotEmpty @Size(max = 100) Set<@NotBlank @Size(max = 255) String> externalAccountIds) {
}
