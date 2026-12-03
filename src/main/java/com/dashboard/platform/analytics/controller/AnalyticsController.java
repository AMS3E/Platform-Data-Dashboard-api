package com.dashboard.platform.analytics.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.analytics.dto.response.AudienceResponse;
import com.dashboard.platform.analytics.dto.request.AudienceQueryRequest;
import com.dashboard.platform.analytics.dto.request.AnalyticsQueryRequest;
import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.analytics.dto.request.ContentQueryRequest;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.dto.response.ContentItemResponse;
import com.dashboard.platform.analytics.dto.response.MetricSeriesResponse;
import com.dashboard.platform.analytics.dto.response.TrendResponse;
import com.dashboard.platform.analytics.service.AnalyticsQueryService;
import com.dashboard.platform.common.response.ItemsResponse;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Owner-scoped analytics. Dates are inclusive, in each account's reporting time zone. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('analytics:read')")
@Tag(name = "Analytics")
public class AnalyticsController {

    private final AnalyticsQueryService analyticsQueryService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/accounts/{id}/metrics")
    @Operation(summary = "Stored time series for one account (bucketed by each metric's aggregation rule)")
    public ItemsResponse<MetricSeriesResponse> accountMetrics(@PathVariable UUID id,
            @Valid @ParameterObject @ModelAttribute AnalyticsQueryRequest request) {
        return new ItemsResponse<>(analyticsQueryService.accountSeries(currentUserProvider.requireUserId(), id, request));
    }

    @GetMapping("/api/accounts/{id}/content")
    @Operation(summary = "Content performance for one account")
    public PageResponse<ContentItemResponse> accountContent(@PathVariable UUID id,
            @Valid @ParameterObject @ModelAttribute ContentQueryRequest request, @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return analyticsQueryService.content(currentUserProvider.requireUserId(), id, request, pageable);
    }

    @GetMapping("/api/accounts/{id}/content/summary")
    @Operation(summary = "The content of one account that the query selects, summed up (count and lifetime counts per metric)")
    public com.dashboard.platform.analytics.dto.response.ContentSummaryResponse accountContentSummary(@PathVariable UUID id,
            @Valid @ParameterObject @ModelAttribute ContentQueryRequest request) {
        return analyticsQueryService.contentSummary(currentUserProvider.requireUserId(), id, request);
    }

    @GetMapping("/api/accounts/{id}/content/published")
    @Operation(summary = "Content of one account per publication day (count and lifetime counts per metric)")
    public com.dashboard.platform.analytics.dto.response.ContentPublishedResponse accountContentPublished(
            @PathVariable UUID id, @Valid @ParameterObject @ModelAttribute ContentQueryRequest request) {
        return analyticsQueryService.contentPublished(currentUserProvider.requireUserId(), id, request);
    }

    @GetMapping("/api/accounts/{id}/live-counters")
    @Operation(summary = "Hourly live counters of one account (subscribers, followers, lifetime views) as recorded at each sync")
    public com.dashboard.platform.analytics.dto.response.LiveCountersResponse liveCounters(@PathVariable UUID id,
            @Valid @ParameterObject @ModelAttribute com.dashboard.platform.analytics.dto.request.LiveCountersQueryRequest request) {
        return analyticsQueryService.liveCounters(currentUserProvider.requireUserId(), id, request);
    }

    @GetMapping("/api/accounts/{id}/audience")
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Audience breakdowns of one account for an exact range (queried live, cached for an hour)")
    public AudienceResponse audience(@PathVariable UUID id, @Valid @ParameterObject @ModelAttribute AudienceQueryRequest request) {
        return analyticsQueryService.audience(currentUserProvider.requireUserId(), id, request);
    }

    @GetMapping("/api/analytics/content")
    @Operation(summary = "Content performance across the caller's accounts")
    public PageResponse<ContentItemResponse> content(@Valid @ParameterObject @ModelAttribute ContentQueryRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return analyticsQueryService.content(currentUserProvider.requireUserId(), null, request, pageable);
    }

    @GetMapping("/api/analytics/trends")
    @Operation(summary = "Chart series per account and metric, plus annotations for known platform changes")
    public TrendResponse trends(@Valid @ParameterObject @ModelAttribute AnalyticsQueryRequest request) {
        return analyticsQueryService.trends(currentUserProvider.requireUserId(), request);
    }

    @GetMapping("/api/analytics/comparisons")
    @Operation(summary = "Current vs previous period / MoM / QoQ / YoY per account and metric")
    public ItemsResponse<ComparisonResponse> comparisons(@Valid @ParameterObject @ModelAttribute ComparisonQueryRequest request) {
        return new ItemsResponse<>(analyticsQueryService.comparisons(currentUserProvider.requireUserId(), request));
    }
}
