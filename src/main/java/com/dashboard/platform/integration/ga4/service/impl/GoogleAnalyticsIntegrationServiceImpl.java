package com.dashboard.platform.integration.ga4.service.impl;

import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.common.util.Hashing;
import com.dashboard.platform.integration.ga4.client.GoogleAnalyticsApiClient;
import com.dashboard.platform.integration.ga4.config.GoogleAnalyticsProperties;
import com.dashboard.platform.integration.ga4.dto.Ga4Dtos;
import com.dashboard.platform.integration.ga4.service.GoogleAnalyticsIntegrationService;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.CollectionRequest;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.ContentObservation;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.MetricCapability;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import com.dashboard.platform.integration.support.google.GoogleOAuthClient;
import com.dashboard.platform.integration.support.google.GoogleOAuthSettings;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class GoogleAnalyticsIntegrationServiceImpl implements GoogleAnalyticsIntegrationService {

    static final String SCOPE_ANALYTICS = "https://www.googleapis.com/auth/analytics.readonly";
    private static final DateTimeFormatter GA_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int MAX_CONTENT_ID = 255;
    private static final int MAX_TITLE_LENGTH = 1000;

    /** Additive daily metrics (Data API names → catalogue codes); one request holds at most 10 metrics. */
    static final Map<String, String> ADDITIVE_METRICS = orderedMap(
            "sessions", "ga4.sessions",
            "engagedSessions", "ga4.engaged_sessions",
            "screenPageViews", "ga4.page_views",
            "eventCount", "ga4.event_count",
            "keyEvents", "ga4.key_events",
            "userEngagementDuration", "ga4.user_engagement_duration");
    /**
     * User counts and rates: daily values are stored for charts, but a range value can only come from the API for
     * that exact range (users are de-duplicated; rates and averages cannot be added up).
     */
    static final Map<String, String> NON_ADDITIVE_METRICS = orderedMap(
            "activeUsers", "ga4.active_users",
            "newUsers", "ga4.new_users",
            "engagementRate", "ga4.engagement_rate",
            "averageSessionDuration", "ga4.average_session_duration",
            "bounceRate", "ga4.bounce_rate",
            "totalUsers", "ga4.total_users");
    static final String CHANNEL_DIMENSION = "sessionDefaultChannelGroup";
    static final String CHANNEL_CODE = "ga4.sessions_by_channel";

    /** A daily breakdown stored as a dimension metric (one row per day and dimension value). */
    record Breakdown(String dimension, String metric, String code) {
    }

    /** Daily breakdowns: traffic acquisition (channel, source / medium), landing pages and events. */
    static final List<Breakdown> BREAKDOWNS = List.of(
            new Breakdown(CHANNEL_DIMENSION, "sessions", CHANNEL_CODE),
            new Breakdown("sessionSourceMedium", "sessions", "ga4.sessions_by_source_medium"),
            new Breakdown("landingPage", "sessions", "ga4.sessions_by_landing_page"),
            new Breakdown("eventName", "eventCount", "ga4.events_by_name"));
    /** Rows requested per breakdown and chunk, largest values first; smaller values are not stored. */
    static final int BREAKDOWN_ROW_LIMIT = 50_000;
    static final Map<String, String> CONTENT_METRICS = orderedMap(
            "screenPageViews", "ga4.page.views",
            "activeUsers", "ga4.page.active_users");

    private final GoogleAnalyticsProperties properties;
    private final GoogleAnalyticsApiClient api;
    private final GoogleOAuthClient oauth;

    public GoogleAnalyticsIntegrationServiceImpl(GoogleAnalyticsProperties properties, GoogleAnalyticsApiClient api,
            PlatformRestClientFactory factory, Clock clock) {
        this.properties = properties;
        this.api = api;
        this.oauth = new GoogleOAuthClient(new GoogleOAuthSettings(properties.clientId(), properties.clientSecret(),
                properties.authorizeUrl(), properties.tokenUrl(), properties.revokeUrl(), properties.userinfoUrl()),
                factory, clock);
    }

    @Override
    public PlatformCode platform() {
        return PlatformCode.GOOGLE_ANALYTICS;
    }

    @Override
    public boolean isConfigured() {
        return oauth.isConfigured();
    }

    // ---- OAuth -------------------------------------------------------------------------------------------------

    @Override
    public URI authorizationUrl(AuthorizationRequest request) {
        return oauth.authorizationUrl(request);
    }

    @Override
    public TokenSet exchangeCode(AuthorizationCallback callback) {
        return oauth.exchangeCode(callback);
    }

    @Override
    public Optional<TokenSet> refresh(TokenSet current) {
        return Optional.of(oauth.refresh(current));
    }

    @Override
    public void revoke(TokenSet tokens) {
        oauth.revoke(tokens);
    }

    @Override
    public boolean supportsPkce() {
        return true;
    }

    @Override
    public Set<String> requestedScopes() {
        return Set.of(SCOPE_ANALYTICS);
    }

    @Override
    public Set<String> requiredScopes() {
        return Set.of(SCOPE_ANALYTICS);
    }

    // ---- Discovery ---------------------------------------------------------------------------------------------

    @Override
    public List<DiscoveredAccount> discover(TokenSet connectionTokens) {
        SecretValue token = connectionTokens.accessToken();
        List<DiscoveredAccount> result = new ArrayList<>();
        String pageToken = null;
        do {
            Ga4Dtos.AccountSummaries page = api.accountSummaries(pageToken, token);
            if (page.accountSummaries() != null) {
                for (Ga4Dtos.AccountSummary account : page.accountSummaries()) {
                    if (account.propertySummaries() == null) {
                        continue;
                    }
                    for (Ga4Dtos.PropertySummary summary : account.propertySummaries()) {
                        if (result.size() >= properties.maxProperties()) {
                            return result;
                        }
                        result.add(toDiscovered(account, summary, token));
                    }
                }
            }
            pageToken = page.nextPageToken() == null || page.nextPageToken().isBlank() ? null : page.nextPageToken();
        } while (pageToken != null);
        return result;
    }

    private DiscoveredAccount toDiscovered(Ga4Dtos.AccountSummary account, Ga4Dtos.PropertySummary summary,
            SecretValue token) {
        String propertyId = stripPrefix(summary.property(), "properties/");
        String timeZone = null;
        String currency = null;
        try {
            Ga4Dtos.Property property = api.property(propertyId, token);
            timeZone = property.timeZone();
            currency = property.currencyCode();
        } catch (PlatformApiException e) {
            log.debug("GA4 property details unavailable for {}: {}", propertyId, e.getClass().getSimpleName());
        }
        return new DiscoveredAccount(propertyId, AccountType.GA4_PROPERTY,
                summary.displayName() == null ? propertyId : summary.displayName(), account.displayName(), null,
                stripPrefix(account.account(), "accounts/"), validZone(timeZone), currency, Set.of("analytics.readonly"),
                true, null);
    }

    // ---- Collection --------------------------------------------------------------------------------------------

    @Override
    public List<MetricCapability> capabilities(AccountContext account) {
        boolean granted = account.accessMode() == AccessMode.AUTHORIZED
                && account.grantedScopes().contains(SCOPE_ANALYTICS);
        String reason = granted ? null : "The analytics.readonly permission was not granted.";
        List<MetricCapability> result = new ArrayList<>();
        ADDITIVE_METRICS.values().forEach(code -> result.add(new MetricCapability(code, granted, reason)));
        NON_ADDITIVE_METRICS.values().forEach(code -> result.add(new MetricCapability(code, granted, reason)));
        BREAKDOWNS.forEach(b -> result.add(new MetricCapability(b.code(), granted, reason)));
        CONTENT_METRICS.values().forEach(code -> result.add(new MetricCapability(code, granted, reason)));
        return result;
    }

    @Override
    public CollectionResult collectAccountMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        SecretValue token = account.requireCredentials().accessToken();
        String propertyId = account.externalAccountId();
        List<MetricObservation> observations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        LocalDate chunkStart = request.cursor() != null ? LocalDate.parse(request.cursor()) : request.from();
        int calls = 0;
        int pages = 0;
        while (!chunkStart.isAfter(request.to()) && pages < Math.max(1, request.pageBudget())) {
            LocalDate chunkEnd = chunkStart.plusDays(properties.reportChunkDays() - 1L);
            if (chunkEnd.isAfter(request.to())) {
                chunkEnd = request.to();
            }
            List<Ga4Dtos.Named> dateDimension = List.of(new Ga4Dtos.Named("date"));
            Ga4Dtos.RunReportResponse additive = api.runReport(propertyId,
                    report(chunkStart, chunkEnd, dateDimension, ADDITIVE_METRICS.keySet(), null), token);
            Ga4Dtos.RunReportResponse nonAdditive = api.runReport(propertyId,
                    report(chunkStart, chunkEnd, dateDimension, NON_ADDITIVE_METRICS.keySet(), null), token);
            calls += 2;
            observations.addAll(parseDaily(additive, ADDITIVE_METRICS, warnings));
            observations.addAll(parseDaily(nonAdditive, NON_ADDITIVE_METRICS, warnings));
            for (Breakdown breakdown : BREAKDOWNS) {
                Ga4Dtos.RunReportResponse rows = api.runReport(propertyId, report(chunkStart, chunkEnd,
                        List.of(new Ga4Dtos.Named("date"), new Ga4Dtos.Named(breakdown.dimension())),
                        List.of(breakdown.metric()), BREAKDOWN_ROW_LIMIT), token);
                calls++;
                observations.addAll(parseBreakdown(rows, breakdown, warnings));
            }
            chunkStart = chunkEnd.plusDays(1);
            pages++;
        }
        String next = chunkStart.isAfter(request.to()) ? null : chunkStart.toString();
        return new CollectionResult(observations, List.of(), next, calls, calls, warnings);
    }

    /**
     * Top pages over the configured trailing window (default 28 days) ending on the request's last day. Values are
     * stored as a snapshot of that window, not as lifetime totals.
     */
    @Override
    public CollectionResult collectContentMetrics(CollectionRequest request) {
        AccountContext account = request.account();
        SecretValue token = account.requireCredentials().accessToken();
        LocalDate to = request.to();
        LocalDate from = to.minusDays(properties.contentWindowDays() - 1L);
        Ga4Dtos.RunReportResponse report = api.runReport(account.externalAccountId(), report(from, to,
                List.of(new Ga4Dtos.Named("pagePath"), new Ga4Dtos.Named("pageTitle")), CONTENT_METRICS.keySet(),
                properties.maxPages()), token);
        List<String> warnings = new ArrayList<>();
        Set<QualityFlag> flags = flags(report, warnings);
        int pathIndex = report.dimensionIndex("pagePath");
        int titleIndex = report.dimensionIndex("pageTitle");
        Map<String, ContentObservation> byPath = new LinkedHashMap<>();
        if (report.rows() != null && pathIndex >= 0) {
            for (Ga4Dtos.Row row : report.rows()) {
                String path = value(row.dimensionValues(), pathIndex);
                if (path == null || byPath.containsKey(contentId(path))) {
                    continue; // the same path with another title: keep the first (highest views) row
                }
                List<MetricObservation> metrics = new ArrayList<>();
                CONTENT_METRICS.forEach((apiName, code) -> {
                    BigDecimal number = numeric(value(row.metricValues(), report.metricIndex(apiName)));
                    if (number != null) {
                        metrics.add(MetricObservation.snapshot(code, to, number, AccessMode.AUTHORIZED, flags));
                    }
                });
                String title = titleIndex < 0 ? null : value(row.dimensionValues(), titleIndex);
                if (title != null && title.length() > MAX_TITLE_LENGTH) {
                    title = title.substring(0, MAX_TITLE_LENGTH - 1) + "…";
                }
                byPath.put(contentId(path), new ContentObservation(contentId(path), ContentType.WEB_PAGE,
                        title == null || title.isBlank() ? path : title, null, null, null, metrics));
            }
        }
        return new CollectionResult(List.of(), new ArrayList<>(byPath.values()), null, 1, 1, warnings);
    }

    @Override
    public Optional<MetricObservation> queryRangeTotal(AccountContext account, String metricCode, LocalDate from,
            LocalDate to) {
        if (account.accessMode() != AccessMode.AUTHORIZED) {
            return Optional.empty();
        }
        String apiName = apiName(metricCode);
        if (apiName == null) {
            return Optional.empty();
        }
        Ga4Dtos.RunReportResponse report = api.runReport(account.externalAccountId(),
                report(from, to, null, List.of(apiName), null), account.requireCredentials().accessToken());
        Set<QualityFlag> flags = flags(report, new ArrayList<>());
        if (report.rows() == null || report.rows().isEmpty()) {
            // GA4 omits the row when every metric is zero for the range.
            return Optional.of(new MetricObservation(metricCode, PeriodType.DAY, from, to, "", "", BigDecimal.ZERO,
                    AccessMode.AUTHORIZED, flags));
        }
        BigDecimal number = numeric(value(report.rows().getFirst().metricValues(), 0));
        return number == null ? Optional.empty()
                : Optional.of(new MetricObservation(metricCode, PeriodType.DAY, from, to, "", "", number,
                        AccessMode.AUTHORIZED, flags));
    }

    /** Active users by country and by device category for the exact range (Data API, queried live). */
    @Override
    public Optional<AudienceReport> audience(AccountContext account, LocalDate from, LocalDate to) {
        if (account.accessMode() != AccessMode.AUTHORIZED) {
            return Optional.empty();
        }
        SecretValue token = account.requireCredentials().accessToken();
        List<AudienceReport.Breakdown> breakdowns = new ArrayList<>();
        breakdowns.add(new AudienceReport.Breakdown("country", "Countries", "Active users", "COUNT",
                audienceRows(account.externalAccountId(), from, to, "country", 15, token)));
        breakdowns.add(new AudienceReport.Breakdown("device", "Devices", "Active users", "COUNT",
                audienceRows(account.externalAccountId(), from, to, "deviceCategory", 10, token)));
        return Optional.of(new AudienceReport(breakdowns));
    }

    private List<AudienceReport.Row> audienceRows(String propertyId, LocalDate from, LocalDate to, String dimension,
            int limit, SecretValue token) {
        Ga4Dtos.RunReportResponse report = api.runReport(propertyId,
                report(from, to, List.of(new Ga4Dtos.Named(dimension)), List.of("activeUsers"), limit), token);
        int key = report.dimensionIndex(dimension);
        int metric = report.metricIndex("activeUsers");
        if (report.rows() == null || key < 0 || metric < 0) {
            return List.of();
        }
        List<AudienceReport.Row> rows = new ArrayList<>();
        for (Ga4Dtos.Row row : report.rows()) {
            String value = value(row.dimensionValues(), key);
            BigDecimal number = numeric(value(row.metricValues(), metric));
            if (value != null && number != null) {
                rows.add(new AudienceReport.Row(value, value.isEmpty() ? value
                        : Character.toUpperCase(value.charAt(0)) + value.substring(1), number));
            }
        }
        return rows;
    }

    // ---- Data policy -------------------------------------------------------------------------------------------

    /** GA4 keeps processing recent days for up to 48 hours (longer for some sources). */
    @Override
    public int settlingDays() {
        return 3;
    }

    @Override
    public Duration maxHistory() {
        return Duration.ofDays(730);
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    static Ga4Dtos.RunReportRequest report(LocalDate from, LocalDate to, List<Ga4Dtos.Named> dimensions,
            java.util.Collection<String> metrics, Integer limit) {
        List<Ga4Dtos.OrderBy> orderBys = limit == null ? null
                : List.of(new Ga4Dtos.OrderBy(new Ga4Dtos.MetricOrderBy(metrics.iterator().next()), true));
        return new Ga4Dtos.RunReportRequest(List.of(new Ga4Dtos.DateRange(from.toString(), to.toString())), dimensions,
                metrics.stream().map(Ga4Dtos.Named::new).toList(), orderBys,
                limit == null ? 100_000L : limit.longValue(),
                // Daily reports keep zero-valued days so they are stored as 0 rather than missing.
                dimensions == null || limit != null ? null : Boolean.TRUE, Boolean.TRUE);
    }

    private List<MetricObservation> parseDaily(Ga4Dtos.RunReportResponse report, Map<String, String> metrics,
            List<String> warnings) {
        List<MetricObservation> result = new ArrayList<>();
        Set<QualityFlag> flags = flags(report, warnings);
        int dateIndex = report.dimensionIndex("date");
        if (report.rows() == null || dateIndex < 0) {
            return result;
        }
        for (Ga4Dtos.Row row : report.rows()) {
            LocalDate day = parseDate(value(row.dimensionValues(), dateIndex));
            if (day == null) {
                continue;
            }
            metrics.forEach((apiName, code) -> {
                BigDecimal number = numeric(value(row.metricValues(), report.metricIndex(apiName)));
                if (number != null) {
                    result.add(new MetricObservation(code, PeriodType.DAY, day, day, "", "", number,
                            AccessMode.AUTHORIZED, flags));
                }
            });
        }
        return result;
    }

    private List<MetricObservation> parseBreakdown(Ga4Dtos.RunReportResponse report, Breakdown breakdown,
            List<String> warnings) {
        List<MetricObservation> result = new ArrayList<>();
        Set<QualityFlag> flags = flags(report, warnings);
        int dateIndex = report.dimensionIndex("date");
        int valueIndex = report.dimensionIndex(breakdown.dimension());
        int metricIndex = report.metricIndex(breakdown.metric());
        if (report.rows() == null || dateIndex < 0 || valueIndex < 0 || metricIndex < 0) {
            return result;
        }
        if (report.rowCount() != null && report.rowCount() > report.rows().size()) {
            addOnce(warnings, "Google Analytics returned the largest " + report.rows().size() + " " + breakdown.dimension()
                    + " rows; smaller values are not stored.");
        }
        for (Ga4Dtos.Row row : report.rows()) {
            LocalDate day = parseDate(value(row.dimensionValues(), dateIndex));
            String dimensionValue = value(row.dimensionValues(), valueIndex);
            BigDecimal number = numeric(value(row.metricValues(), metricIndex));
            if (day != null && dimensionValue != null && number != null) {
                result.add(new MetricObservation(breakdown.code(), PeriodType.DAY, day, day, breakdown.dimension(),
                        dimensionValue.length() > 255 ? dimensionValue.substring(0, 255) : dimensionValue, number,
                        AccessMode.AUTHORIZED, flags));
            }
        }
        return result;
    }

    /** Maps GA4 report metadata to quality flags (thresholding, sampling, "(other)" row) and user-safe warnings. */
    private static Set<QualityFlag> flags(Ga4Dtos.RunReportResponse report, List<String> warnings) {
        Set<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        Ga4Dtos.Metadata metadata = report.metadata();
        if (metadata == null) {
            return flags;
        }
        if (Boolean.TRUE.equals(metadata.subjectToThresholding())) {
            flags.add(QualityFlag.THRESHOLDED);
            addOnce(warnings, "Google Analytics applied data thresholds; some values are withheld to protect user privacy.");
        }
        if (metadata.samplingMetadatas() != null && !metadata.samplingMetadatas().isEmpty()) {
            flags.add(QualityFlag.SAMPLED);
            addOnce(warnings, "Google Analytics returned sampled data for part of this range.");
        }
        if (Boolean.TRUE.equals(metadata.dataLossFromOtherRow())) {
            flags.add(QualityFlag.OTHER_ROW);
            addOnce(warnings, "Google Analytics grouped some rows into \"(other)\" because of cardinality limits.");
        }
        return flags;
    }

    private static void addOnce(List<String> warnings, String warning) {
        if (!warnings.contains(warning)) {
            warnings.add(warning);
        }
    }

    private static String apiName(String metricCode) {
        for (Map<String, String> map : List.of(ADDITIVE_METRICS, NON_ADDITIVE_METRICS)) {
            for (Map.Entry<String, String> entry : map.entrySet()) {
                if (entry.getValue().equals(metricCode)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /** Content ids are limited to 255 characters; longer page paths keep a readable prefix plus a hash. */
    static String contentId(String path) {
        if (path.length() <= MAX_CONTENT_ID) {
            return path;
        }
        return path.substring(0, MAX_CONTENT_ID - 65) + "#" + Hashing.sha256Hex(path);
    }

    private static String value(List<Ga4Dtos.Value> values, int index) {
        if (values == null || index < 0 || index >= values.size() || values.get(index) == null) {
            return null;
        }
        return values.get(index).value();
    }

    static LocalDate parseDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value, GA_DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static BigDecimal numeric(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String validZone(String zone) {
        if (zone == null || zone.isBlank()) {
            return "UTC";
        }
        try {
            return ZoneId.of(zone).getId();
        } catch (RuntimeException e) {
            return "UTC";
        }
    }

    private static String stripPrefix(String value, String prefix) {
        return value != null && value.startsWith(prefix) ? value.substring(prefix.length()) : value;
    }

    private static Map<String, String> orderedMap(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}
