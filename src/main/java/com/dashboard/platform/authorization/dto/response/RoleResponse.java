package com.dashboard.platform.authorization.dto.response;

import java.util.Set;

public record RoleResponse(String code, String name, String description, Set<String> permissions) {
}
