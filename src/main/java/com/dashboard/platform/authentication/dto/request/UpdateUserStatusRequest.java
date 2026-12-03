package com.dashboard.platform.authentication.dto.request;

import com.dashboard.platform.authentication.entity.UserStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(@NotNull UserStatus status) {
}
