package com.dashboard.platform.authentication.dto.request;

import com.dashboard.platform.authentication.entity.UserStatus;
import jakarta.validation.constraints.Size;

public record UserSearchRequest(@Size(max = 100) String q, UserStatus status) {
}
