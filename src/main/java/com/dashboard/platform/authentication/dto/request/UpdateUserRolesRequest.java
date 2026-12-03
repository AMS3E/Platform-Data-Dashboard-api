package com.dashboard.platform.authentication.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.Set;

public record UpdateUserRolesRequest(@NotEmpty @Size(max = 10) Set<@NotBlank @Size(max = 64) String> roles) {
}
