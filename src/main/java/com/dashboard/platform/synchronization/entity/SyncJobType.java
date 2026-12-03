package com.dashboard.platform.synchronization.entity;

/**
 * ACCOUNT_METRICS: incremental sync (daily analytics and content analytics; platforms without a separate statistics
 * track also read their counts here). CHANNEL_STATISTICS: the account's current statistics only (counts, name,
 * avatar), for platforms that read them separately (YouTube Data API). CONTENT_METRICS: current statistics of the
 * account and its content items (YouTube: every video's counts and details). BACKFILL: initial historical collection
 * (everything). HISTORY_REFRESH: re-reads older daily analytics (YouTube: the last 13 months of channel values) that
 * the platform revises after the incremental runs' revision window, replacing changed values (daily analytics only, no
 * content or report files). TOKEN_VALIDATION: periodic authorization re-check (YouTube policy). RETENTION_PURGE is
 * reserved.
 *
 * <p>Jobs belong to one of two tracks, and an account has at most one queued or running job per track, so current
 * statistics never wait for analytics and the other way round (database column {@code sync_track}).
 */
public enum SyncJobType {
    ACCOUNT_METRICS,
    CHANNEL_STATISTICS,
    CONTENT_METRICS,
    BACKFILL,
    HISTORY_REFRESH,
    TOKEN_VALIDATION,
    RETENTION_PURGE;

    /** Job types of the current-statistics track (YouTube Data API); every other type is in the analytics track. */
    public static final java.util.Set<SyncJobType> STATISTICS_TRACK =
            java.util.Collections.unmodifiableSet(java.util.EnumSet.of(CHANNEL_STATISTICS, CONTENT_METRICS));

    /** Job types of the analytics track. */
    public static final java.util.Set<SyncJobType> ANALYTICS_TRACK =
            java.util.Collections.unmodifiableSet(java.util.EnumSet.complementOf(java.util.EnumSet.of(CHANNEL_STATISTICS,
                    CONTENT_METRICS)));

    public boolean statisticsTrack() {
        return STATISTICS_TRACK.contains(this);
    }
}
