package com.dashboard.platform.security;

import java.util.Set;
import java.util.UUID;

/** The signed-in application user, reconstructed from the validated access token. */
public record AuthenticatedUser(UUID id, String email, String displayName, Set<String> roles,
        Set<String> permissions) {

    public boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
