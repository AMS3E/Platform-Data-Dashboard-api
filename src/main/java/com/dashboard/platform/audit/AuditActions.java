package com.dashboard.platform.audit;

/** Audit action codes. Values are stable because they are stored and searched. */
public final class AuditActions {

    public static final String USER_REGISTERED = "USER_REGISTERED";
    public static final String LOGIN_SUCCEEDED = "LOGIN_SUCCEEDED";
    public static final String LOGIN_FAILED = "LOGIN_FAILED";
    public static final String ACCOUNT_LOCKED = "ACCOUNT_LOCKED";
    public static final String LOGOUT = "LOGOUT";
    public static final String PASSWORD_CHANGED = "PASSWORD_CHANGED";
    public static final String REFRESH_TOKEN_REUSE_DETECTED = "REFRESH_TOKEN_REUSE_DETECTED";
    public static final String USER_STATUS_CHANGED = "USER_STATUS_CHANGED";
    public static final String USER_ROLES_CHANGED = "USER_ROLES_CHANGED";
    public static final String BOOTSTRAP_ADMIN_CREATED = "BOOTSTRAP_ADMIN_CREATED";

    public static final String CONNECTION_CREATED = "CONNECTION_CREATED";
    public static final String CONNECTION_RECONNECTED = "CONNECTION_RECONNECTED";
    public static final String CONNECTION_FAILED = "CONNECTION_FAILED";
    public static final String CONNECTION_DISCONNECTED = "CONNECTION_DISCONNECTED";
    public static final String CONNECTION_REVOKED_BY_PLATFORM = "CONNECTION_REVOKED_BY_PLATFORM";
    public static final String OAUTH_CALLBACK_REJECTED = "OAUTH_CALLBACK_REJECTED";
    public static final String ACCOUNT_ADDED = "ACCOUNT_ADDED";
    public static final String PUBLIC_ACCOUNT_ADDED = "PUBLIC_ACCOUNT_ADDED";
    public static final String ACCOUNT_REMOVED = "ACCOUNT_REMOVED";
    /** An authorized account moved to (or was restored on) a working sign-in after a sign-in or a disconnect. */
    public static final String ACCOUNT_RELINKED = "ACCOUNT_RELINKED";
    /** A sign-in no longer gives access to an account it was linked to, and no other sign-in of the owner does. */
    public static final String ACCOUNT_ACCESS_LOST = "ACCOUNT_ACCESS_LOST";
    public static final String SYNC_TRIGGERED = "SYNC_TRIGGERED";
    public static final String DATA_PURGED = "DATA_PURGED";
    public static final String DATA_DELETION_REQUESTED = "DATA_DELETION_REQUESTED";
    public static final String TOKEN_REFRESHED = "TOKEN_REFRESHED";

    private AuditActions() {
    }
}
