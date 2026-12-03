package com.dashboard.platform.analytics.service;

import com.dashboard.platform.analytics.dto.request.LiveCountersQueryRequest;
import com.dashboard.platform.analytics.dto.response.AudienceResponse;
import com.dashboard.platform.analytics.dto.response.LiveCountersResponse;
import com.dashboard.platform.analytics.dto.request.AudienceQueryRequest;
import com.dashboard.platform.analytics.dto.request.AnalyticsQueryRequest;
import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.analytics.dto.request.ContentQueryRequest;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.dto.response.ContentItemResponse;
import com.dashboard.platform.analytics.dto.response.MetricSeriesResponse;
import com.dashboard.platform.analytics.dto.response.TrendResponse;
import com.dashboard.platform.common.response.PageResponse;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** Owner-scoped analytics reads: time series, trends, comparisons and content performance. */
public interface AnalyticsQueryService {

    List<MetricSeriesResponse> accountSeries(UUID ownerUserId, UUID accountId, AnalyticsQueryRequest request);

    TrendResponse trends(UUID ownerUserId, AnalyticsQueryRequest request);

    List<ComparisonResponse> comparisons(UUID ownerUserId, ComparisonQueryRequest request);

    /**
     * The content of one account that the query selects, summed up: how many items, and per metric the sum of each
     * item's latest value (lifetime counts), read up to the same day as the content list.
     */
    com.dashboard.platform.analytics.dto.response.ContentSummaryResponse contentSummary(UUID ownerUserId, UUID accountId,
            ContentQueryRequest request);

    /**
     * The content of one account published on each day from {@code from} to {@code to} (days in the account's time
     * zone): how many items and the sums of their lifetime counts, read up to the same day as the content list.
     */
    com.dashboard.platform.analytics.dto.response.ContentPublishedResponse contentPublished(UUID ownerUserId,
            UUID accountId, ContentQueryRequest request);

    PageResponse<ContentItemResponse> content(UUID ownerUserId, UUID accountId, ContentQueryRequest request,
            Pageable pageable);

    /** Hourly live-counter samples of one owned account within the window. */
    LiveCountersResponse liveCounters(UUID ownerUserId, UUID accountId, LiveCountersQueryRequest request);

    /** Live audience breakdowns of one owned account for the exact range (cached for an hour). */
    AudienceResponse audience(UUID ownerUserId, UUID accountId, AudienceQueryRequest request);
}
