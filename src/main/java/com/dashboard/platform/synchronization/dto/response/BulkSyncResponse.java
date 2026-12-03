package com.dashboard.platform.synchronization.dto.response;

import java.util.List;

/**
 * Result of a manual synchronisation of several accounts (one connection, or all of the caller's accounts).
 * Accounts that cannot be queued are counted instead of failing the whole request.
 *
 * @param requested            accounts considered
 * @param queued               jobs queued now (listed in {@code jobs})
 * @param alreadyRunning       accounts that already had a queued or running job
 * @param needsReauthorization accounts whose authorization must be renewed first (Reconnect)
 */
public record BulkSyncResponse(int requested, int queued, int alreadyRunning, int needsReauthorization,
        List<SyncJobResponse> jobs) {
}
