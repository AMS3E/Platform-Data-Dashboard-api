package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PlatformCode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One content item with its values. {@code description}: the platform's text for it (a TikTok caption, a YouTube
 * description), null when it has none; it can equal the title (TikTok uses the caption as title when a video has none).
 */
public record ContentItemResponse(UUID id, UUID accountId, PlatformCode platform, String externalContentId,
        ContentType contentType, String title, String description, String permalink, String thumbnailUrl,
        Instant publishedAt, Map<String, ContentMetricValueResponse> metrics, String primaryMetricCode,
        List<SeriesPointResponse> trend) {
}
