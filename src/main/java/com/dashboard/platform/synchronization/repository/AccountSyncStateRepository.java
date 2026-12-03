package com.dashboard.platform.synchronization.repository;

import java.util.Map;
import java.util.UUID;

/**
 * Small per-account key/value store for the sync engine and collectors: a platform report job id, the creation
 * time of the last downloaded report, the backfill version. Rows go away with the account and when its
 * authorized data is purged.
 */
public interface AccountSyncStateRepository {

    /** Engine key: the {@code PlatformDataPolicy#backfillVersion()} of the account's last successful backfill. */
    String BACKFILL_VERSION = "sync.backfillVersion";

    /** Engine key: when older daily analytics were last read again in full (history refresh or full backfill). */
    String HISTORY_REFRESHED_AT = "sync.historyRefreshedAt";

    Map<String, String> findAll(UUID accountId);

    void putAll(UUID accountId, Map<String, String> values);
}
