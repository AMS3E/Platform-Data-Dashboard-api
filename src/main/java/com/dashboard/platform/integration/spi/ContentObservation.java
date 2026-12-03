package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.ContentType;
import java.time.Instant;
import java.util.List;

/**
 * A content item (video, post, page path) with its metric values.
 *
 * @param contentType null when the collector does not know it: a new item is stored as {@link ContentType#VIDEO}, a
 *                    stored item keeps its type
 * @param attributes  details from the platform's content API, or null to leave the stored details unchanged
 */
public record ContentObservation(String externalContentId, ContentType contentType, String title, String permalink,
        String thumbnailUrl, Instant publishedAt, List<MetricObservation> metrics, ContentAttributes attributes) {

    public ContentObservation {
        metrics = metrics == null ? List.of() : List.copyOf(metrics);
    }

    public ContentObservation(String externalContentId, ContentType contentType, String title, String permalink,
            String thumbnailUrl, Instant publishedAt, List<MetricObservation> metrics) {
        this(externalContentId, contentType, title, permalink, thumbnailUrl, publishedAt, metrics, null);
    }
}
