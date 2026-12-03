package com.dashboard.platform.analytics.service;

/** Platform data-retention rules (e.g. YouTube public statistics ≤ 30 days) and purge-on-revocation. */
public interface DataRetentionService {

    /** Deletes public-basis data older than each platform's public retention period. Returns deleted rows. */
    int purgeExpiredPublicData();

    /** Deletes live-counter samples older than the sample retention (a week). */
    int purgeOldSamples();

    /**
     * Deletes content items (with their metric history) that the platform stopped returning more than the removed
     * content retention ago: YouTube policy III.E.4.b, data of deleted videos is not kept. Returns deleted items.
     */
    int purgeRemovedContent();

    /**
     * Deletes per-content daily values older than each platform's content history retention (TikTok: 90 days), keeping
     * every item's newest value per metric. Returns deleted rows.
     */
    int purgeOldContentHistory();
}
