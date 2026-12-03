package com.dashboard.platform.synchronization.dto;

/** How current an account's data is, from the user's point of view. */
public enum SyncState {
    /** Added, first sync not run yet. */
    CONNECTED,
    /** The history import (backfill) is running: numbers are still incomplete. */
    IMPORTING,
    /** A regular sync is running. */
    SYNCING,
    /** The last sync succeeded and the platform's newest published day is as recent as usual. */
    UP_TO_DATE,
    /** The dashboard has not synced for longer than planned, or the platform publishes later than usual. */
    DATA_DELAYED,
    /** The last sync failed (it is retried automatically). */
    SYNC_FAILED,
    /** The sign-in ended or lost a permission: the owner must reconnect. */
    AUTHORIZATION_EXPIRED
}
