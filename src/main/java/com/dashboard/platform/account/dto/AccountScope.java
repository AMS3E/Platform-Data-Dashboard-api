package com.dashboard.platform.account.dto;

/** OWN: the caller's accounts. ALL: every user's accounts (metadata only; requires account:read-all). */
public enum AccountScope {
    OWN,
    ALL
}
