package com.dashboard.platform.security;

/** Custom claim names in application access tokens. */
public final class JwtClaimNames {

    public static final String EMAIL = "email";
    public static final String NAME = "name";
    public static final String ROLES = "roles";
    public static final String PERMISSIONS = "perms";

    private JwtClaimNames() {
    }
}
