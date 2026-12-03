package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.ContentType;
import java.util.List;

/**
 * Metric values for a content item that an earlier step already stored (for example per-video values from a bulk
 * report). Only the values are written; the item's title and link stay as they are.
 *
 * @param contentType a type inferred from analytics (YouTube: the content type with the most views), or null; it
 *                    replaces the stored type only when that type was not confirmed by the platform's own lists
 */
public record ContentMetricsUpdate(String externalContentId, List<MetricObservation> metrics, ContentType contentType) {

    public ContentMetricsUpdate {
        metrics = metrics == null ? List.of() : List.copyOf(metrics);
    }

    public ContentMetricsUpdate(String externalContentId, List<MetricObservation> metrics) {
        this(externalContentId, metrics, null);
    }
}
