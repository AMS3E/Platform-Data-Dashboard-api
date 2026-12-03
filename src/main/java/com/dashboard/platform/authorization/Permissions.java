package com.dashboard.platform.authorization;

/** Permission codes (seeded by Liquibase changeset 0001-3) and role codes. */
public final class Permissions {

    public static final String INTEGRATION_MANAGE = "integration:manage";
    public static final String ANALYTICS_READ = "analytics:read";
    public static final String SYNC_RUN = "sync:run";
    public static final String SYNC_READ = "sync:read";
    public static final String ACCOUNT_READ_ALL = "account:read-all";
    public static final String USER_MANAGE = "user:manage";
    public static final String AUDIT_READ = "audit:read";

    public static final String ROLE_USER = "USER";
    public static final String ROLE_ADMIN = "ADMIN";

    private Permissions() {
    }
}
