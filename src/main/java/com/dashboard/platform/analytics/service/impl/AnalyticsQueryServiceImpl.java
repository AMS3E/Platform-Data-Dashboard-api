package com.dashboard.platform.analytics.service.impl;

import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.analytics.support.LiveAudience;
import com.dashboard.platform.analytics.dto.response.AudienceResponse;
import com.dashboard.platform.analytics.dto.request.AudienceQueryRequest;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.analytics.dto.CompareMode;
import com.dashboard.platform.analytics.dto.Granularity;
import com.dashboard.platform.analytics.dto.request.AnalyticsQueryRequest;
import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.analytics.dto.request.ContentQueryRequest;
import com.dashboard.platform.analytics.dto.ContentSort;
import com.dashboard.platform.analytics.dto.response.ChartAnnotationResponse;
import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.analytics.dto.response.ContentItemResponse;
import com.dashboard.platform.analytics.dto.response.ContentMetricValueResponse;
import com.dashboard.platform.analytics.dto.response.MetricSeriesResponse;
import com.dashboard.platform.analytics.dto.response.SeriesPointResponse;
import com.dashboard.platform.analytics.dto.response.TrendResponse;
import com.dashboard.platform.analytics.entity.AccountMetric;
import com.dashboard.platform.analytics.entity.ContentItem;
import com.dashboard.platform.analytics.entity.ContentMetric;
import com.dashboard.platform.analytics.repository.AccountMetricRepository;
import com.dashboard.platform.analytics.repository.ContentItemRepository;
import com.dashboard.platform.analytics.repository.ContentMetricRepository;
import com.dashboard.platform.analytics.service.AnalyticsAggregationService;
import com.dashboard.platform.analytics.service.AnalyticsQueryService;
import com.dashboard.platform.analytics.support.ComparisonPeriods;
import com.dashboard.platform.analytics.support.DateRange;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.metric.entity.Aggregation;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.entity.MetricScope;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalyticsQueryServiceImpl implements AnalyticsQueryService {

    private static final int MAX_DIMENSION_SERIES = 8;
    /** Platform-documented changes that cause step changes in historical series. */
    private static final List<ChartAnnotationResponse> KNOWN_ANNOTATIONS = List.of(
            new ChartAnnotationResponse(LocalDate.of(2025, 3, 31), PlatformCode.YOUTUBE,
                    "YouTube changed how Shorts views are counted"),
            new ChartAnnotationResponse(LocalDate.of(2025, 11, 15), PlatformCode.FACEBOOK,
                    "Meta replaced Page impressions/reach with views/viewers"),
            new ChartAnnotationResponse(LocalDate.of(2026, 8, 24), PlatformCode.YOUTUBE,
                    "YouTube changed how views are counted for all videos"));

    private final PlatformAccountService accountService;
    private final MetricDefinitionService metricDefinitionService;
    private final LiveAudience liveAudience;
    private final AccountMetricRepository metricRepository;
    private final ContentItemRepository contentItemRepository;
    private final ContentMetricRepository contentMetricRepository;
    private final AnalyticsAggregationService aggregationService;
    private final com.dashboard.platform.analytics.repository.MetricSampleRepository sampleRepository;
    private final com.dashboard.platform.integration.service.PlatformIntegrationRegistry registry;

    @Override
    public List<MetricSeriesResponse> accountSeries(UUID ownerUserId, UUID accountId, AnalyticsQueryRequest request) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        DateRange range = new DateRange(request.from(), request.to());
        Granularity granularity = request.granularity() != null ? request.granularity()
                : ComparisonPeriods.defaultGranularity(range);
        List<MetricDefinition> definitions = request.metrics() == null || request.metrics().isEmpty()
                ? accountMetrics(account.getPlatform())
                : request.metrics().stream().map(code -> requireAccountMetric(account.getPlatform(), code)).toList();
        List<MetricSeriesResponse> series = new ArrayList<>();
        definitions.forEach(d -> series.addAll(series(account, d, range, granularity)));
        return series;
    }

    @Override
    public TrendResponse trends(UUID ownerUserId, AnalyticsQueryRequest request) {
        if (request.metrics() == null || request.metrics().isEmpty()) {
            throw new BadRequestException("validation-failed", "At least one metric is required.");
        }
        DateRange range = new DateRange(request.from(), request.to());
        Granularity granularity = request.granularity() != null ? request.granularity()
                : ComparisonPeriods.defaultGranularity(range);
        List<MetricSeriesResponse> series = new ArrayList<>();
        Set<PlatformCode> platformsInResult = EnumSet.noneOf(PlatformCode.class);
        for (PlatformAccount account : ownedAccounts(ownerUserId, null, request.accountIds())) {
            Map<String, MetricDefinition> definitions = metricDefinitionService.definitionsByCode(account.getPlatform());
            for (String code : request.metrics()) {
                MetricDefinition definition = definitions.get(code);
                if (definition != null && definition.getScope() == MetricScope.ACCOUNT) {
                    series.addAll(series(account, definition, range, granularity));
                    platformsInResult.add(account.getPlatform());
                }
            }
        }
        List<ChartAnnotationResponse> annotations = KNOWN_ANNOTATIONS.stream()
                .filter(a -> platformsInResult.contains(a.platform()) && range.contains(a.date()))
                .toList();
        return new TrendResponse(range.from(), range.to(), granularity, series, annotations);
    }

    @Override
    public List<ComparisonResponse> comparisons(UUID ownerUserId, ComparisonQueryRequest request) {
        DateRange range = new DateRange(request.from(), request.to());
        CompareMode mode = request.compare() == null ? CompareMode.PREVIOUS_PERIOD : request.compare();
        List<ComparisonResponse> result = new ArrayList<>();
        for (PlatformAccount account : ownedAccounts(ownerUserId, request.platforms(), request.accountIds())) {
            List<MetricDefinition> definitions = request.metrics() == null || request.metrics().isEmpty()
                    ? metricDefinitionService.headlineMetrics(account.getPlatform())
                    : request.metrics().stream()
                            .map(code -> metricDefinitionService.find(account.getPlatform(), code).orElse(null))
                            .filter(d -> d != null && d.getScope() == MetricScope.ACCOUNT).toList();
            result.addAll(aggregationService.compareAll(account, definitions, range, mode));
        }
        return result;
    }

    @Override
    public PageResponse<ContentItemResponse> content(UUID ownerUserId, UUID accountId, ContentQueryRequest request,
            Pageable pageable) {
        List<PlatformAccount> accounts = accountId != null
                ? List.of(accountService.requireOwned(ownerUserId, accountId))
                : ownedAccounts(ownerUserId, request.platform(), request.accountIds());
        if (accounts.isEmpty()) {
            return new PageResponse<>(List.of(), new com.dashboard.platform.common.response.PageMeta(
                    pageable.getPageNumber(), pageable.getPageSize(), 0, 0));
        }
        Map<UUID, PlatformAccount> byId = accounts.stream().collect(Collectors.toMap(PlatformAccount::getId, a -> a));
        Set<ContentType> types = request.contentType() == null ? EnumSet.allOf(ContentType.class)
                : EnumSet.of(request.contentType());
        boolean filterTitle = request.q() != null && !request.q().isBlank();
        String pattern = titlePattern(request);
        Page<ContentItem> items;
        if (request.sort() == ContentSort.VIEWS) {
            List<Integer> viewMetricIds = accounts.stream().map(PlatformAccount::getPlatform).distinct()
                    .map(platform -> metricDefinitionService.definitionsByCode(platform).get(PRIMARY_VIEW_METRIC.get(platform)))
                    .filter(java.util.Objects::nonNull).map(MetricDefinition::getId).toList();
            List<UUID> snapshotAccounts = accounts.stream()
                    .filter(a -> !valuesThrough(a.getPlatform(), request).equals(request.to()))
                    .map(PlatformAccount::getId).toList();
            LocalDate snapshotThrough = request.snapshotThrough() == null ? request.to()
                    : later(request.to(), request.snapshotThrough());
            items = contentItemRepository.findForAccountsByViews(byId.keySet(),
                    types.stream().map(Enum::name).toList(), viewMetricIds.isEmpty() ? List.of(-1) : viewMetricIds,
                    request.to().plusDays(1), snapshotAccounts.isEmpty() ? List.of(new UUID(0, 0)) : snapshotAccounts,
                    snapshotThrough.plusDays(1), filterTitle, pattern, request.filtersPublished(),
                    request.publishedFromOrMin(), request.publishedBeforeOrMax(),
                    PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100)));
        } else {
            items = contentItemRepository.findForAccounts(byId.keySet(), types, filterTitle, pattern,
                    request.filtersPublished(), request.publishedFromOrMin(), request.publishedBeforeOrMax(),
                    PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100),
                            Sort.by(Sort.Order.desc("publishedAt").nullsLast())));
        }
        ContentValues values = contentValues(items.getContent(), byId, request);
        return PageResponse.from(items, item -> {
            PlatformAccount account = byId.get(item.getPlatformAccountId());
            String primary = PRIMARY_VIEW_METRIC.get(account.getPlatform());
            return new ContentItemResponse(item.getId(), item.getPlatformAccountId(), account.getPlatform(),
                    item.getExternalContentId(), item.getContentType(), item.getTitle(), item.getDescription(),
                    item.getPermalink(),
                    item.getThumbnailUrl(), item.getPublishedAt(),
                    values.byItem().getOrDefault(item.getId(), Map.of()), primary,
                    contentTrend(account.getPlatform(), primary,
                            values.trendRows().getOrDefault(item.getId(), List.of()),
                            valuesThrough(account.getPlatform(), request)));
        });
    }

    @Override
    public com.dashboard.platform.analytics.dto.response.LiveCountersResponse liveCounters(UUID ownerUserId,
            UUID accountId, com.dashboard.platform.analytics.dto.request.LiveCountersQueryRequest request) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        Map<Integer, MetricDefinition> definitions = new HashMap<>();
        metricDefinitionService.definitionsByCode(account.getPlatform()).values().forEach(d -> definitions.put(d.getId(), d));
        Map<Integer, List<com.dashboard.platform.analytics.dto.response.LiveCountersResponse.Point>> points = new LinkedHashMap<>();
        sampleRepository.findBetween(account.getId(), request.from(), request.to()).forEach(s -> points
                .computeIfAbsent(s.metricDefinitionId(), k -> new ArrayList<>())
                .add(new com.dashboard.platform.analytics.dto.response.LiveCountersResponse.Point(s.sampledAt(), s.value())));
        List<com.dashboard.platform.analytics.dto.response.LiveCountersResponse.Series> series = points.entrySet().stream()
                .filter(e -> definitions.containsKey(e.getKey()))
                .sorted(Comparator.comparingInt(e -> definitions.get(e.getKey()).getDisplayOrder()))
                .map(e -> {
                    MetricDefinition d = definitions.get(e.getKey());
                    return new com.dashboard.platform.analytics.dto.response.LiveCountersResponse.Series(d.getCode(),
                            d.getDisplayName(), d.getUnit(), List.copyOf(e.getValue()));
                }).toList();
        return new com.dashboard.platform.analytics.dto.response.LiveCountersResponse(account.getId(),
                account.getPlatform(), request.from(), request.to(), series);
    }

    @Override
    public AudienceResponse audience(UUID ownerUserId, UUID accountId, AudienceQueryRequest request) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        String reason = switch (account.getPlatform()) {
            case YOUTUBE -> account.getAccessMode() == AccessMode.AUTHORIZED ? null
                    : "Audience data needs the channel owner's sign-in (YouTube Analytics API). Public channels only show public statistics.";
            case GOOGLE_ANALYTICS -> null;
            case FACEBOOK -> account.getAccessMode() == AccessMode.AUTHORIZED ? null
                    : "Audience data needs the Page's Facebook sign-in.";
            case TIKTOK -> "Audience breakdowns are not collected for TikTok accounts yet.";
        };
        if (reason != null) {
            return new AudienceResponse(account.getId(), account.getPlatform(), request.from(), request.to(), false, reason, List.of());
        }
        AudienceReport report = liveAudience.fetch(account.getId(), String.valueOf(account.analyticsDataVersion()),
                account.getPlatform(), accountService.toContext(account), request.from(), request.to());
        if (report == null) {
            String unavailable = account.getPlatform() == PlatformCode.FACEBOOK
                    ? "Facebook did not return follower countries or cities for this Page. Meta provides them only when "
                            + "enough people are represented (and with the read_insights permission), and no longer "
                            + "provides age or gender for Pages."
                    : "The platform did not return audience data for this period. Try again later or reconnect the account.";
            return new AudienceResponse(account.getId(), account.getPlatform(), request.from(), request.to(), false,
                    unavailable, List.of());
        }
        return new AudienceResponse(account.getId(), account.getPlatform(), request.from(), request.to(), true, null,
                report.breakdowns().stream().map(b -> new AudienceResponse.Breakdown(b.key(), b.title(), b.metricLabel(),
                        b.unit(), b.rows().stream().map(r -> new AudienceResponse.Row(r.key(), r.label(), r.value())).toList()))
                        .toList());
    }

    // ---------------------------------------------------------------------------------------------------------

    private List<MetricSeriesResponse> series(PlatformAccount account, MetricDefinition definition, DateRange range,
            Granularity granularity) {
        List<DateRange> buckets = ComparisonPeriods.buckets(range, granularity);
        return switch (definition.getAggregation()) {
            case SUM -> sumSeries(account, definition, range, granularity, buckets);
            case LAST -> List.of(lastSeries(account, definition, range, granularity, buckets));
            case NON_ADDITIVE -> List.of(nonAdditiveSeries(account, definition, range, granularity, buckets));
            case RATIO -> List.of(ratioSeries(account, definition, range, granularity, buckets));
        };
    }

    private List<MetricSeriesResponse> sumSeries(PlatformAccount account, MetricDefinition definition, DateRange range,
            Granularity granularity, List<DateRange> buckets) {
        List<AccountMetric> rows = rows(account, definition, PeriodType.DAY, range);
        Map<String, List<AccountMetric>> byDimension = rows.stream()
                .collect(Collectors.groupingBy(AccountMetric::getDimensionValue, LinkedHashMap::new, Collectors.toList()));
        List<String> dimensions = byDimension.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<String, List<AccountMetric>> e) -> e.getValue().stream()
                        .map(AccountMetric::getValue).reduce(BigDecimal.ZERO, BigDecimal::add)).reversed())
                .map(Map.Entry::getKey).limit(definition.getDimensionKey() == null ? 1 : MAX_DIMENSION_SERIES).toList();
        if (dimensions.isEmpty()) {
            dimensions = List.of("");
        }
        List<MetricSeriesResponse> result = new ArrayList<>();
        for (String dimension : dimensions) {
            List<List<AccountMetric>> perBucket = byBucket(byDimension.getOrDefault(dimension, List.of()), buckets);
            List<SeriesPointResponse> points = new ArrayList<>(buckets.size());
            for (int i = 0; i < buckets.size(); i++) {
                DateRange bucket = buckets.get(i);
                List<AccountMetric> inBucket = perBucket.get(i);
                BigDecimal value = inBucket.isEmpty() ? null
                        : inBucket.stream().map(AccountMetric::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
                Set<QualityFlag> flags = flags(inBucket);
                if (!inBucket.isEmpty() && inBucket.size() < bucket.days()) {
                    flags.add(QualityFlag.PARTIAL_DATA);
                }
                points.add(new SeriesPointResponse(bucket.from(), bucket.to(), value, flags));
            }
            result.add(response(account, definition, granularity, definition.getDimensionKey(),
                    dimension.isEmpty() ? null : dimension, points));
        }
        return result;
    }

    private MetricSeriesResponse lastSeries(PlatformAccount account, MetricDefinition definition, DateRange range,
            Granularity granularity, List<DateRange> buckets) {
        List<List<AccountMetric>> perBucket = byBucket(rows(account, definition, PeriodType.INSTANT, range), buckets);
        List<SeriesPointResponse> points = new ArrayList<>(buckets.size());
        for (int i = 0; i < buckets.size(); i++) {
            DateRange bucket = buckets.get(i);
            points.add(perBucket.get(i).stream().max(Comparator.comparing(AccountMetric::getPeriodStart))
                    .map(m -> new SeriesPointResponse(bucket.from(), bucket.to(), m.getValue(), flags(List.of(m))))
                    .orElseGet(() -> new SeriesPointResponse(bucket.from(), bucket.to(), null,
                            EnumSet.of(QualityFlag.NO_SNAPSHOT))));
        }
        return response(account, definition, granularity, null, null, points);
    }

    private MetricSeriesResponse nonAdditiveSeries(PlatformAccount account, MetricDefinition definition,
            DateRange range, Granularity granularity, List<DateRange> buckets) {
        PeriodType type = switch (granularity) {
            case DAY -> PeriodType.DAY;
            case WEEK -> PeriodType.WEEK;
            case MONTH -> PeriodType.MONTH;
            case QUARTER -> PeriodType.QUARTER;
        };
        // An average is only shown for a period the platform reported exactly (never combined from shorter ones).
        Map<DateRange, AccountMetric> exact = new HashMap<>();
        rows(account, definition, type, range).stream().filter(m -> m.getDimensionKey().isEmpty())
                .forEach(m -> exact.putIfAbsent(new DateRange(m.getPeriodStart(), m.getPeriodEnd()), m));
        List<SeriesPointResponse> points = buckets.stream().map(bucket -> java.util.Optional.ofNullable(exact.get(bucket))
                .map(m -> new SeriesPointResponse(bucket.from(), bucket.to(), m.getValue(), flags(List.of(m))))
                .orElseGet(() -> new SeriesPointResponse(bucket.from(), bucket.to(), null,
                        EnumSet.of(QualityFlag.NOT_AVAILABLE_FOR_RANGE)))).toList();
        return response(account, definition, granularity, null, null, points);
    }

    private MetricSeriesResponse ratioSeries(PlatformAccount account, MetricDefinition definition, DateRange range,
            Granularity granularity, List<DateRange> buckets) {
        MetricDefinition numerator = metricDefinitionService.require(account.getPlatform(), definition.getNumeratorCode());
        MetricDefinition denominator = metricDefinitionService.require(account.getPlatform(), definition.getDenominatorCode());
        List<List<AccountMetric>> numRows = byBucket(undimensioned(rows(account, numerator, PeriodType.DAY, range)), buckets);
        List<List<AccountMetric>> denRows = byBucket(undimensioned(rows(account, denominator, PeriodType.DAY, range)), buckets);
        List<SeriesPointResponse> points = new ArrayList<>(buckets.size());
        for (int i = 0; i < buckets.size(); i++) {
            DateRange bucket = buckets.get(i);
            BigDecimal num = sum(numRows.get(i));
            BigDecimal den = sum(denRows.get(i));
            BigDecimal value = num == null || den == null || den.signum() == 0 ? null
                    : num.divide(den, 6, RoundingMode.HALF_UP);
            points.add(new SeriesPointResponse(bucket.from(), bucket.to(), value, EnumSet.noneOf(QualityFlag.class)));
        }
        return response(account, definition, granularity, null, null, points);
    }

    /** The case-insensitive LIKE pattern of the title search ("%" without one), with LIKE's wildcards escaped. */
    private static String titlePattern(ContentQueryRequest request) {
        return request.q() != null && !request.q().isBlank()
                ? "%" + request.q().trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
                : "%";
    }

    @Override
    public com.dashboard.platform.analytics.dto.response.ContentSummaryResponse contentSummary(UUID ownerUserId,
            UUID accountId, ContentQueryRequest request) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        Set<ContentType> types = request.contentType() == null ? EnumSet.allOf(ContentType.class)
                : EnumSet.of(request.contentType());
        boolean filterTitle = request.q() != null && !request.q().isBlank();
        String pattern = titlePattern(request);
        long count = contentItemRepository.findForAccounts(List.of(account.getId()), types, filterTitle, pattern,
                request.filtersPublished(), request.publishedFromOrMin(), request.publishedBeforeOrMax(),
                PageRequest.of(0, 1)).getTotalElements();
        // Lifetime counts (the latest value of each item), read up to the same day as the content list.
        Map<Integer, MetricDefinition> counts = metricDefinitionService.definitionsByCode(account.getPlatform()).values()
                .stream().filter(d -> d.getScope() == MetricScope.CONTENT && d.getAggregation() == Aggregation.LAST)
                .collect(Collectors.toMap(MetricDefinition::getId, d -> d));
        LocalDate through = valuesThrough(account.getPlatform(), request);
        Map<String, com.dashboard.platform.analytics.dto.response.ContentSummaryResponse.MetricTotal> metrics =
                new LinkedHashMap<>();
        if (count > 0 && !counts.isEmpty()) {
            contentItemRepository.sumLatestForAccounts(List.of(account.getId()), types.stream().map(Enum::name).toList(),
                    counts.keySet(), through.minusDays(CONTENT_SNAPSHOT_LOOKBACK_DAYS), through.plusDays(1), filterTitle,
                    pattern, request.filtersPublished(), request.publishedFromOrMin(), request.publishedBeforeOrMax())
                    .forEach(sum -> metrics.put(counts.get(sum.getMetricDefinitionId()).getCode(),
                            new com.dashboard.platform.analytics.dto.response.ContentSummaryResponse.MetricTotal(
                                    sum.getTotal(), sum.getItems())));
        }
        return new com.dashboard.platform.analytics.dto.response.ContentSummaryResponse(count, through, metrics);
    }

    @Override
    public com.dashboard.platform.analytics.dto.response.ContentPublishedResponse contentPublished(UUID ownerUserId,
            UUID accountId, ContentQueryRequest request) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        List<String> types = (request.contentType() == null ? EnumSet.allOf(ContentType.class)
                : EnumSet.of(request.contentType())).stream().map(Enum::name).toList();
        String zone = account.getReportingTimezone() == null ? "UTC" : account.getReportingTimezone();
        java.time.ZoneId zoneId = java.time.ZoneId.of(zone);
        java.time.Instant publishedFrom = request.from().atStartOfDay(zoneId).toInstant();
        java.time.Instant publishedBefore = request.to().plusDays(1).atStartOfDay(zoneId).toInstant();
        Map<Integer, MetricDefinition> counts = metricDefinitionService.definitionsByCode(account.getPlatform()).values()
                .stream().filter(d -> d.getScope() == MetricScope.CONTENT && d.getAggregation() == Aggregation.LAST)
                .collect(Collectors.toMap(MetricDefinition::getId, d -> d));
        LocalDate through = valuesThrough(account.getPlatform(), request);

        Map<LocalDate, Long> items = new java.util.TreeMap<>();
        contentItemRepository.countPublishedPerDay(account.getId(), types, zone, publishedFrom, publishedBefore)
                .forEach(row -> items.put(LocalDate.parse(row.getDay()), row.getItems()));
        Map<LocalDate, Map<String, com.dashboard.platform.analytics.dto.response.ContentSummaryResponse.MetricTotal>> sums =
                new HashMap<>();
        if (!items.isEmpty() && !counts.isEmpty()) {
            contentItemRepository.sumLatestPerPublishedDay(account.getId(), types, counts.keySet(),
                    through.minusDays(CONTENT_SNAPSHOT_LOOKBACK_DAYS), through.plusDays(1), zone, publishedFrom,
                    publishedBefore).forEach(row -> sums.computeIfAbsent(LocalDate.parse(row.getDay()), k -> new LinkedHashMap<>())
                    .put(counts.get(row.getMetricDefinitionId()).getCode(),
                            new com.dashboard.platform.analytics.dto.response.ContentSummaryResponse.MetricTotal(
                                    row.getTotal(), row.getItems())));
        }
        return new com.dashboard.platform.analytics.dto.response.ContentPublishedResponse(through, items.entrySet().stream()
                .map(e -> new com.dashboard.platform.analytics.dto.response.ContentPublishedResponse.Day(e.getKey(),
                        e.getValue(), sums.getOrDefault(e.getKey(), Map.of())))
                .toList());
    }

    /** The view metric each platform reports per content item; used for the trend and for "sort by views". */
    static final Map<PlatformCode, String> PRIMARY_VIEW_METRIC = Map.of(
            PlatformCode.YOUTUBE, "youtube.video.views",
            PlatformCode.FACEBOOK, "facebook.post.views",
            PlatformCode.TIKTOK, "tiktok.video.views",
            PlatformCode.GOOGLE_ANALYTICS, "ga4.page.views");
    private static final int CONTENT_TREND_DAYS = 30;
    /** How far back the latest snapshot of a content metric is looked for. */
    private static final int CONTENT_SNAPSHOT_LOOKBACK_DAYS = 730;
    /**
     * Per-video daily values YouTube's Analytics API returns only for days with views. They are complete for a video
     * that has the marker snapshot (written each time its analytics are read), within the stored daily window, so a
     * missing total there means zero rather than "not recorded".
     */
    private static final String YOUTUBE_VIDEO_ANALYTICS_MARKER = "youtube.video.lifetime_watch_time";
    private static final Set<String> YOUTUBE_VIDEO_DAILY_CODES = Set.of("youtube.video.period_views",
            "youtube.video.period_watch_time", "youtube.video.period_subscribers_gained");
    private static final int YOUTUBE_VIDEO_DAILY_WINDOW_DAYS = 730;

    /** Metric values per content item, and the rows behind each item's views trend. */
    private record ContentValues(Map<UUID, Map<String, ContentMetricValueResponse>> byItem,
            Map<UUID, List<ContentMetric>> trendRows) {
    }

    /**
     * The last day whose content values a platform's items show: the end of the range, or for platforms that report
     * current totals only (TikTok) the later {@code snapshotThrough} the dashboard sends when the range runs up to now.
     */
    private LocalDate valuesThrough(PlatformCode platform, ContentQueryRequest request) {
        if (request.snapshotThrough() == null
                || registry.dataPolicy(platform).maxHistory().compareTo(java.time.Duration.ofDays(1)) > 0) {
            return request.to();
        }
        return later(request.to(), request.snapshotThrough());
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return b.isAfter(a) ? b : a;
    }

    /** Recorded snapshots of the item's view metric over the last 30 days up to {@code through} (as provided). */
    private List<SeriesPointResponse> contentTrend(PlatformCode platform, String code, List<ContentMetric> rows,
            LocalDate through) {
        MetricDefinition definition = code == null ? null : metricDefinitionService.definitionsByCode(platform).get(code);
        if (definition == null) {
            return List.of();
        }
        LocalDate from = through.minusDays(CONTENT_TREND_DAYS - 1L);
        return rows.stream()
                .filter(m -> m.getMetricDefinitionId().equals(definition.getId()))
                .filter(m -> !m.getPeriodStart().isBefore(from) && !m.getPeriodStart().isAfter(through.plusDays(1)))
                .sorted(Comparator.comparing(ContentMetric::getPeriodStart))
                .map(m -> new SeriesPointResponse(m.getPeriodStart(), m.getPeriodEnd(), m.getValue(), contentFlags(List.of(m))))
                .toList();
    }

    /**
     * Values for one page of content: daily metrics summed over the range (in SQL), the latest value of every other
     * metric (snapshots, daily rates), and the primary view metric's recent snapshots for the trend.
     */
    private ContentValues contentValues(List<ContentItem> items, Map<UUID, PlatformAccount> accounts,
            ContentQueryRequest request) {
        if (items.isEmpty()) {
            return new ContentValues(Map.of(), Map.of());
        }
        Map<Integer, MetricDefinition> definitions = new HashMap<>();
        accounts.values().stream().map(PlatformAccount::getPlatform).distinct().forEach(platform ->
                metricDefinitionService.definitionsByCode(platform).values().stream()
                        .filter(d -> d.getScope() == MetricScope.CONTENT)
                        .forEach(d -> definitions.put(d.getId(), d)));
        List<Integer> summed = definitions.values().stream().filter(d -> d.getAggregation() == Aggregation.SUM)
                .map(MetricDefinition::getId).toList();
        List<UUID> itemIds = items.stream().map(ContentItem::getId).toList();
        // Items are read up to their platform's last day (TikTok may read later than the range end, see valuesThrough).
        Map<LocalDate, List<UUID>> itemsByThrough = items.stream().collect(Collectors.groupingBy(
                item -> valuesThrough(accounts.get(item.getPlatformAccountId()).getPlatform(), request),
                Collectors.mapping(ContentItem::getId, Collectors.toList())));

        Map<UUID, Map<String, ContentMetricValueResponse>> byItem = new HashMap<>();
        itemsByThrough.forEach((through, ids) -> contentMetricRepository.findLatestForItems(ids,
                summed.isEmpty() ? List.of(-1) : summed, through.minusDays(CONTENT_SNAPSHOT_LOOKBACK_DAYS),
                through.plusDays(1)).forEach(m -> {
                    MetricDefinition definition = definitions.get(m.getMetricDefinitionId());
                    if (definition != null) {
                        byItem.computeIfAbsent(m.getContentItemId(), k -> new LinkedHashMap<>()).put(definition.getCode(),
                                new ContentMetricValueResponse(m.getValue(), m.getPeriodEnd(), contentFlags(List.of(m))));
                    }
                }));
        if (!summed.isEmpty()) {
            contentMetricRepository.sumDailyForItems(itemIds, summed, request.from(), request.to()).forEach(t -> {
                MetricDefinition definition = definitions.get(t.getMetricDefinitionId());
                if (definition != null) {
                    Set<QualityFlag> flags = Boolean.TRUE.equals(t.getProvisional())
                            ? EnumSet.of(QualityFlag.PROVISIONAL) : EnumSet.noneOf(QualityFlag.class);
                    byItem.computeIfAbsent(t.getContentItemId(), k -> new LinkedHashMap<>()).put(definition.getCode(),
                            new ContentMetricValueResponse(t.getTotal(), request.to(), flags));
                }
            });
        }
        byItem.values().forEach(values -> {
            ContentMetricValueResponse marker = values.get(YOUTUBE_VIDEO_ANALYTICS_MARKER);
            if (marker != null && !request.from().isBefore(marker.asOf().minusDays(YOUTUBE_VIDEO_DAILY_WINDOW_DAYS - 1L))) {
                YOUTUBE_VIDEO_DAILY_CODES.forEach(code -> values.putIfAbsent(code,
                        new ContentMetricValueResponse(BigDecimal.ZERO, request.to(), EnumSet.noneOf(QualityFlag.class))));
            }
        });

        List<Integer> primaryIds = accounts.values().stream().map(PlatformAccount::getPlatform).distinct()
                .map(platform -> metricDefinitionService.definitionsByCode(platform).get(PRIMARY_VIEW_METRIC.get(platform)))
                .filter(java.util.Objects::nonNull).map(MetricDefinition::getId).toList();
        Map<UUID, List<ContentMetric>> trendRows = new HashMap<>();
        if (!primaryIds.isEmpty()) {
            itemsByThrough.forEach((through, ids) -> contentMetricRepository.findSeriesForItems(ids, primaryIds,
                    through.minusDays(CONTENT_TREND_DAYS - 1L), through.plusDays(1))
                    .forEach(m -> trendRows.computeIfAbsent(m.getContentItemId(), k -> new ArrayList<>()).add(m)));
        }
        return new ContentValues(byItem, trendRows);
    }

    private List<PlatformAccount> ownedAccounts(UUID ownerUserId, Collection<PlatformCode> platforms,
            Collection<UUID> accountIds) {
        List<PlatformAccount> accounts = accountService.listOwned(ownerUserId, platforms);
        if (accountIds == null || accountIds.isEmpty()) {
            return accounts;
        }
        return accounts.stream().filter(a -> accountIds.contains(a.getId())).toList();
    }

    private List<MetricDefinition> accountMetrics(PlatformCode platform) {
        return metricDefinitionService.definitionsByCode(platform).values().stream()
                .filter(d -> d.getScope() == MetricScope.ACCOUNT && !d.isDeprecated()).toList();
    }

    private MetricDefinition requireAccountMetric(PlatformCode platform, String code) {
        MetricDefinition definition = metricDefinitionService.require(platform, code);
        if (definition.getScope() != MetricScope.ACCOUNT) {
            throw new BadRequestException("unknown-metric", "'" + code + "' is a content metric.");
        }
        return definition;
    }

    private List<AccountMetric> rows(PlatformAccount account, MetricDefinition definition, PeriodType type,
            DateRange range) {
        return metricRepository.findSeries(account.getId(), List.of(definition.getId()), type, range.from(), range.to());
    }

    private static List<AccountMetric> undimensioned(List<AccountMetric> rows) {
        return rows.stream().filter(m -> m.getDimensionKey().isEmpty()).toList();
    }

    private static BigDecimal sum(List<AccountMetric> rows) {
        return rows.isEmpty() ? null : rows.stream().map(AccountMetric::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * The rows of each bucket, by the day each row starts on. Buckets are consecutive and sorted, so each row is placed
     * with a binary search (a 20-year daily chart has thousands of buckets and rows).
     */
    static List<List<AccountMetric>> byBucket(List<AccountMetric> rows, List<DateRange> buckets) {
        List<List<AccountMetric>> result = new ArrayList<>(buckets.size());
        for (int i = 0; i < buckets.size(); i++) {
            result.add(new ArrayList<>());
        }
        for (AccountMetric row : rows) {
            int index = bucketIndex(buckets, row.getPeriodStart());
            if (index >= 0) {
                result.get(index).add(row);
            }
        }
        return result;
    }

    static int bucketIndex(List<DateRange> buckets, LocalDate day) {
        int low = 0;
        int high = buckets.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            DateRange bucket = buckets.get(mid);
            if (day.isBefore(bucket.from())) {
                high = mid - 1;
            } else if (day.isAfter(bucket.to())) {
                low = mid + 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private MetricSeriesResponse response(PlatformAccount account, MetricDefinition definition, Granularity granularity,
            String dimensionKey, String dimensionValue, List<SeriesPointResponse> points) {
        return new MetricSeriesResponse(account.getId(), account.getDisplayName(), account.getPlatform(),
                definition.getCode(), definition.getDisplayName(), definition.getUnit(), definition.getAggregation(),
                granularity, dimensionKey, dimensionValue, points);
    }

    private static Set<QualityFlag> flags(List<AccountMetric> rows) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        rows.forEach(r -> r.getQualityFlags().forEach(f -> parse(f, flags)));
        return flags;
    }

    private static Set<QualityFlag> contentFlags(List<ContentMetric> rows) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        rows.forEach(r -> r.getQualityFlags().forEach(f -> parse(f, flags)));
        return flags;
    }

    private static void parse(String flag, Set<QualityFlag> into) {
        try {
            into.add(QualityFlag.valueOf(flag));
        } catch (IllegalArgumentException ignored) {
            // unknown flag
        }
    }
}
