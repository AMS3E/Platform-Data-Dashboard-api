package com.dashboard.platform.authentication.entity;

public enum RefreshTokenRevocationReason {
    ROTATED,
    LOGOUT,
    REUSE_DETECTED,
    PASSWORD_CHANGED,
    USER_DISABLED
}
