package com.dashboard.platform.integration.spi;

import java.time.Instant;

/**
 * Details of a content item from the platform's content API (YouTube Data API {@code videos.list}). A null attributes
 * object, or a null field, leaves the stored value unchanged.
 *
 * @param description     the item's description as the platform returns it (may be empty)
 * @param durationSeconds length in seconds; null when unknown (for example a live stream that has not started)
 * @param privacyStatus   the platform's visibility value (YouTube: public, unlisted, private)
 * @param liveScheduledAt when a live stream is scheduled to start
 * @param liveStartedAt   when a live stream actually started
 * @param liveEndedAt     when a live stream actually ended
 * @param typeConfirmed   whether the observation's content type comes from the platform's own lists (YouTube: the
 *                        channel's videos, Shorts and live lists); a confirmed type is not replaced by a type inferred
 *                        from analytics
 */
public record ContentAttributes(String description, Integer durationSeconds, String privacyStatus,
        Instant liveScheduledAt, Instant liveStartedAt, Instant liveEndedAt, boolean typeConfirmed) {
}
