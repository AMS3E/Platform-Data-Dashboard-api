package com.dashboard.platform.ga4report.service.impl;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.ApiException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.exception.UnprocessableException;
import com.dashboard.platform.ga4report.dto.Ga4CohortGranularity;
import com.dashboard.platform.ga4report.dto.Ga4FilterOperator;
import com.dashboard.platform.ga4report.dto.request.Ga4ReportBatchRequest;
import com.dashboard.platform.ga4report.dto.request.Ga4ReportFilter;
import com.dashboard.platform.ga4report.dto.request.Ga4ReportQuery;
import com.dashboard.platform.ga4report.dto.response.Ga4CatalogResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4RealtimeResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4ReportBatchResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4ReportResult;
import com.dashboard.platform.ga4report.service.Ga4ReportService;
import com.dashboard.platform.ga4report.support.Ga4Errors;
import com.dashboard.platform.ga4report.support.Ga4QuotaGuard;
import com.dashboard.platform.integration.ga4.client.GoogleAnalyticsApiClient;
import com.dashboard.platform.integration.ga4.dto.Ga4Dtos;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.SecretValue;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class Ga4ReportServiceImpl implements Ga4ReportService {

    /** Dimensions Google may withhold for privacy (demographics, interests, audiences): limited per hour. */
    static final Set<String> THRESHOLDED = Set.of("userAgeBracket", "userGender", "brandingInterest", "audienceId",
            "audienceName");
    /** Time dimensions: a comparison range keeps its own rows (aligned by position), sorted by the dimension. */
    static final Set<String> TIME_DIMENSIONS = Set.of("date", "dateHour", "dateHourMinute", "day", "dayOfWeek",
            "dayOfWeekName", "hour", "isoWeek", "isoYear", "isoYearIsoWeek", "minute", "month", "nthDay", "nthHour",
            "nthMinute", "nthMonth", "nthWeek", "nthYear", "week", "year", "yearMonth", "yearWeek");
    /** Dimensions whose values sort as numbers. */
    static final Set<String> NUMERIC_DIMENSIONS = Set.of("day", "dayOfWeek", "hour", "isoWeek", "isoYear", "minute",
            "month", "nthDay", "nthHour", "nthMinute", "nthMonth", "nthWeek", "nthYear", "week", "year",
            "cohortNthDay", "cohortNthWeek", "cohortNthMonth");
    static final Pattern NAME = Pattern.compile("[A-Za-z0-9_:.]{1,100}");
    static final int DEFAULT_LIMIT = 100;
    static final int MAX_LIMIT = 10_000;
    static final int BATCH_SIZE = 5;
    static final Duration REALTIME_TTL = Duration.ofSeconds(30);
    static final String CATALOG_CACHE = "ga4Catalog";
    static final String REPORT_CACHE = "ga4Reports";

    private final PlatformAccountService accountService;
    private final GoogleAnalyticsApiClient api;
    private final Ga4QuotaGuard guard;
    private final CacheManager cacheManager;
    private final Clock clock;
    /** Realtime answers for 30 seconds, per backend instance (the shared cache keeps everything for an hour). */
    /** Realtime answers by account and user property, kept for {@link #REALTIME_TTL}. */
    private final Map<String, Ga4RealtimeResponse> realtime = new ConcurrentHashMap<>();

    // =============================================================================================================
    // Catalog
    // =============================================================================================================

    @Override
    public Ga4CatalogResponse catalog(UUID ownerUserId, UUID accountId) {
        PlatformAccount account = requireProperty(ownerUserId, accountId);
        return cached(CATALOG_CACHE, account.getId().toString(), Ga4CatalogResponse.class, () -> loadCatalog(account));
    }

    private Ga4CatalogResponse loadCatalog(PlatformAccount account) {
        String property = account.getExternalAccountId();
        SecretValue token = token(account);
        List<String> warnings = new ArrayList<>();
        Ga4Dtos.MetadataResponse metadata = live(() -> guard.call(property, 0, () -> api.metadata(property, token)));
        Ga4Dtos.Property settings = optional(warnings, "property settings",
                () -> guard.call(property, 0, () -> api.property(property, token)));
        Ga4Dtos.DataStreams streams = optional(warnings, "data streams",
                () -> guard.call(property, 0, () -> api.dataStreams(property, token)));
        Ga4Dtos.KeyEvents keyEvents = optional(warnings, "key events",
                () -> guard.call(property, 0, () -> api.keyEvents(property, token)));
        Ga4CatalogResponse.Availability availability = optional(warnings, "data checks",
                () -> availability(account, token));

        List<Ga4CatalogResponse.Field> dimensions = metadata.dimensions() == null ? List.of()
                : metadata.dimensions().stream().map(d -> new Ga4CatalogResponse.Field(d.apiName(), d.uiName(),
                        d.description(), d.category(), null, Boolean.TRUE.equals(d.customDefinition()))).toList();
        List<Ga4CatalogResponse.Field> metrics = metadata.metrics() == null ? List.of()
                : metadata.metrics().stream().map(m -> new Ga4CatalogResponse.Field(m.apiName(), m.uiName(),
                        m.description(), m.category(), m.type(), Boolean.TRUE.equals(m.customDefinition()))).toList();
        List<Ga4CatalogResponse.Stream> streamList = streams == null || streams.dataStreams() == null ? List.of()
                : streams.dataStreams().stream().map(s -> new Ga4CatalogResponse.Stream(s.displayName(), s.type(),
                        s.webStreamData() != null ? s.webStreamData().defaultUri()
                                : s.androidAppStreamData() != null ? s.androidAppStreamData().packageName()
                                : s.iosAppStreamData() != null ? s.iosAppStreamData().bundleId() : null)).toList();
        List<String> keyEventNames = keyEvents == null || keyEvents.keyEvents() == null ? List.of()
                : keyEvents.keyEvents().stream().map(Ga4Dtos.KeyEvent::eventName).filter(java.util.Objects::nonNull).toList();
        return new Ga4CatalogResponse(property,
                settings != null && settings.displayName() != null ? settings.displayName() : account.getDisplayName(),
                settings != null && settings.timeZone() != null ? settings.timeZone() : account.getReportingTimezone(),
                settings != null && settings.currencyCode() != null ? settings.currencyCode() : account.getCurrencyCode(),
                account.getDataAvailableThrough(), streamList, keyEventNames, dimensions, metrics, availability,
                List.copyOf(warnings));
    }

    /** Last 365 days: users, ecommerce, key events (one report) and age brackets other than "unknown" (another). */
    private Ga4CatalogResponse.Availability availability(PlatformAccount account, SecretValue token) {
        LocalDate to = LocalDate.now(clock.withZone(account.zoneId()));
        List<Ga4Dtos.NamedRange> year = List.of(new Ga4Dtos.NamedRange(to.minusDays(364).toString(), to.toString(), null));
        Ga4Dtos.ReportRequest totals = new Ga4Dtos.ReportRequest(year, null,
                named(List.of("totalUsers", "ecommercePurchases", "purchaseRevenue", "keyEvents")), null, null, null,
                null, null, null);
        Ga4Dtos.ReportRequest ages = new Ga4Dtos.ReportRequest(year, named(List.of("userAgeBracket")),
                named(List.of("activeUsers")), null, null, 10L, null, null, null);
        String property = account.getExternalAccountId();
        List<Ga4Dtos.FullReport> reports = guard.call(property, 1,
                () -> api.batchRunReports(property, new Ga4Dtos.BatchRequest(List.of(totals, ages)), token)).reports();
        if (reports == null || reports.size() < 2) {
            return null;
        }
        Ga4Dtos.FullReport sums = reports.get(0);
        List<BigDecimal> values = sums.rows() == null || sums.rows().isEmpty() ? List.of() : metricValues(sums.rows().getFirst());
        Function<Integer, Boolean> positive = i -> i < values.size() && values.get(i) != null && values.get(i).signum() > 0;
        boolean demographics = false;
        Ga4Dtos.FullReport ageReport = reports.get(1);
        if (ageReport.rows() != null) {
            for (Ga4Dtos.Row row : ageReport.rows()) {
                if (row.dimensionValues() == null || row.dimensionValues().isEmpty() || metricValues(row).isEmpty()) {
                    continue;
                }
                String bracket = row.dimensionValues().getFirst().value();
                BigDecimal users = metricValues(row).getFirst();
                if (bracket != null && !bracket.isBlank() && !"unknown".equalsIgnoreCase(bracket)
                        && !"(not set)".equals(bracket) && users != null && users.signum() > 0) {
                    demographics = true;
                }
            }
        }
        return new Ga4CatalogResponse.Availability(positive.apply(0), positive.apply(1) || positive.apply(2),
                positive.apply(3), demographics);
    }

    // =============================================================================================================
    // Reports
    // =============================================================================================================

    @Override
    public Ga4ReportBatchResponse reports(UUID ownerUserId, UUID accountId, Ga4ReportBatchRequest request) {
        PlatformAccount account = requireProperty(ownerUserId, accountId);
        Ga4CatalogResponse catalog = catalog(ownerUserId, accountId);
        Set<String> dimensions = names(catalog.dimensions());
        Set<String> metrics = names(catalog.metrics());
        request.reports().forEach(q -> validate(q, dimensions, metrics));

        Cache cache = cacheManager.getCache(REPORT_CACHE);
        List<Ga4ReportResult> results = new ArrayList<>(request.reports().size());
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < request.reports().size(); i++) {
            Ga4ReportResult hit = cache == null ? null : cache.get(cacheKey(account, request.reports().get(i)), Ga4ReportResult.class);
            results.add(hit);
            if (hit == null) {
                missing.add(i);
            }
        }
        if (!missing.isEmpty()) {
            List<Ga4ReportQuery> queries = missing.stream().map(request.reports()::get).toList();
            List<Ga4ReportResult> fresh = run(account, queries);
            for (int k = 0; k < missing.size(); k++) {
                results.set(missing.get(k), fresh.get(k));
                if (cache != null) {
                    cache.put(cacheKey(account, queries.get(k)), fresh.get(k));
                }
            }
        }
        return new Ga4ReportBatchResponse(results);
    }

    private List<Ga4ReportResult> run(PlatformAccount account, List<Ga4ReportQuery> queries) {
        String property = account.getExternalAccountId();
        SecretValue token = token(account);
        List<Ga4Dtos.FullReport> current = batch(property, queries, queries.stream().map(q -> request(q, null)).toList(), token);
        // The comparison range, asked for once the current rows are known (they pick the rows to compare).
        // A comparison limited to the current rows' values also asks for the comparison range's own totals.
        List<Integer> comparing = new ArrayList<>();
        List<Ga4ReportQuery> previousQueries = new ArrayList<>();
        List<Ga4Dtos.ReportRequest> previousRequests = new ArrayList<>();
        List<Integer> totalled = new ArrayList<>();
        List<Ga4ReportQuery> totalsQueries = new ArrayList<>();
        for (int i = 0; i < queries.size(); i++) {
            Ga4ReportQuery q = queries.get(i);
            if (q.compares() && q.cohort() == null) {
                comparing.add(i);
                previousQueries.add(q);
                previousRequests.add(request(q, current.get(i)));
                if (limitedToCurrentRows(q, current.get(i))) {
                    totalled.add(i);
                    totalsQueries.add(comparisonTotals(q));
                }
            }
        }
        previousQueries.addAll(totalsQueries);
        totalsQueries.forEach(t -> previousRequests.add(request(t, null)));
        List<Ga4Dtos.FullReport> previous = previousRequests.isEmpty() ? List.of()
                : batch(property, previousQueries, previousRequests, token);
        List<Ga4ReportResult> results = new ArrayList<>();
        for (int i = 0; i < queries.size(); i++) {
            int p = comparing.indexOf(i);
            int t = totalled.indexOf(i);
            results.add(result(queries.get(i), current.get(i), p < 0 ? null : previous.get(p),
                    t < 0 ? null : previous.get(comparing.size() + t)));
        }
        return results;
    }

    /** Batches of five; each batch counts its potentially thresholded reports. */
    private List<Ga4Dtos.FullReport> batch(String property, List<Ga4ReportQuery> queries,
            List<Ga4Dtos.ReportRequest> requests, SecretValue token) {
        List<Ga4Dtos.FullReport> reports = new ArrayList<>();
        for (int start = 0; start < requests.size(); start += BATCH_SIZE) {
            List<Ga4Dtos.ReportRequest> chunk = requests.subList(start, Math.min(start + BATCH_SIZE, requests.size()));
            int thresholded = (int) queries.subList(start, start + chunk.size()).stream().filter(this::thresholded).count();
            Ga4Dtos.BatchResponse response = live(() -> guard.call(property, thresholded,
                    () -> api.batchRunReports(property, new Ga4Dtos.BatchRequest(chunk), token)));
            if (response.reports() == null || response.reports().size() != chunk.size()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "ga4-unavailable",
                        "Google Analytics returned an incomplete answer. Try again.");
            }
            reports.addAll(response.reports());
        }
        return reports;
    }

    /**
     * A comparison of one non-time dimension asks only for the current rows' values, so its totals would cover those
     * rows only; the comparison range's totals are then asked for separately.
     */
    static boolean limitedToCurrentRows(Ga4ReportQuery q, Ga4Dtos.FullReport currentReport) {
        List<String> dims = q.dimensionsOrEmpty();
        return dims.size() == 1 && !TIME_DIMENSIONS.contains(dims.getFirst()) && !firstValues(currentReport).isEmpty();
    }

    /** The comparison range's totals of a query: its metrics and filters over the comparison range, no dimensions. */
    static Ga4ReportQuery comparisonTotals(Ga4ReportQuery q) {
        return new Ga4ReportQuery(List.of(), q.metrics(), q.compareFrom(), q.compareTo(), null, null, q.filters(), null,
                null, 1, null, null);
    }

    /**
     * The Data API request of a query: its own range, or with {@code currentReport} the comparison range. A
     * comparison of a single non-time dimension asks only for the values of the current rows.
     */
    Ga4Dtos.ReportRequest request(Ga4ReportQuery q, Ga4Dtos.FullReport currentReport) {
        boolean previous = currentReport != null;
        if (q.cohort() != null) {
            List<String> dims = List.of("cohort", cohortNth(q.cohort().granularity()));
            return new Ga4Dtos.ReportRequest(null, named(dims), named(q.metrics()), filter(q.filtersOrEmpty(), null),
                    null, (long) MAX_LIMIT, null, List.of(dimensionOrder("cohort", false), dimensionOrder(dims.get(1), false)),
                    cohortSpec(q));
        }
        List<String> dims = q.dimensionsOrEmpty();
        LocalDate from = previous ? q.compareFrom() : q.from();
        LocalDate to = previous ? q.compareTo() : q.to();
        long limit = q.limit() == null ? DEFAULT_LIMIT : q.limit();
        Long offset = previous || q.offset() == null || q.offset() == 0 ? null : q.offset().longValue();
        Ga4Dtos.Filter only = null;
        if (previous && limitedToCurrentRows(q, currentReport)) {
            List<String> values = new ArrayList<>(new LinkedHashSet<>(firstValues(currentReport)));
            only = new Ga4Dtos.Filter(dims.getFirst(), null, new Ga4Dtos.InListFilter(values, true));
            limit = values.size();
        } else if (previous && !dims.isEmpty() && !TIME_DIMENSIONS.contains(dims.getFirst())) {
            limit = MAX_LIMIT; // several dimensions: the matching rows are found among the top ones
        }
        return new Ga4Dtos.ReportRequest(List.of(new Ga4Dtos.NamedRange(from.toString(), to.toString(), null)),
                dims.isEmpty() ? null : named(dims), named(q.metrics()), filter(q.filtersOrEmpty(), only), offset,
                limit, List.of("TOTAL"), orderBys(q, dims), null);
    }

    private List<Ga4Dtos.Order> orderBys(Ga4ReportQuery q, List<String> dims) {
        if (q.orderBy() != null && q.metrics().contains(q.orderBy())) {
            return List.of(new Ga4Dtos.Order(null, new Ga4Dtos.MetricOrderBy(q.orderBy()), !Boolean.FALSE.equals(q.desc())));
        }
        if (q.orderBy() != null && dims.contains(q.orderBy())) {
            return List.of(dimensionOrder(q.orderBy(), Boolean.TRUE.equals(q.desc())));
        }
        if (!dims.isEmpty() && TIME_DIMENSIONS.contains(dims.getFirst())) {
            return List.of(dimensionOrder(dims.getFirst(), false));
        }
        return List.of(new Ga4Dtos.Order(null, new Ga4Dtos.MetricOrderBy(q.metrics().getFirst()), true));
    }

    private static Ga4Dtos.Order dimensionOrder(String dimension, boolean desc) {
        return new Ga4Dtos.Order(new Ga4Dtos.DimensionOrder(dimension,
                NUMERIC_DIMENSIONS.contains(dimension) ? "NUMERIC" : "ALPHANUMERIC"), null, desc);
    }

    private static Ga4Dtos.FilterExpression filter(List<Ga4ReportFilter> filters, Ga4Dtos.Filter extra) {
        List<Ga4Dtos.FilterExpression> expressions = new ArrayList<>();
        for (Ga4ReportFilter f : filters) {
            List<Ga4Dtos.FilterExpression> any = f.fields().stream()
                    .map(field -> new Ga4Dtos.FilterExpression(null, null, match(field, f))).toList();
            Ga4Dtos.FilterExpression expression = any.size() == 1 ? any.getFirst()
                    : new Ga4Dtos.FilterExpression(null, new Ga4Dtos.ExpressionList(any), null, null);
            expressions.add(f.excluded() ? new Ga4Dtos.FilterExpression(null, expression, null) : expression);
        }
        if (extra != null) {
            expressions.add(new Ga4Dtos.FilterExpression(null, null, extra));
        }
        if (expressions.isEmpty()) {
            return null;
        }
        return expressions.size() == 1 ? expressions.getFirst()
                : new Ga4Dtos.FilterExpression(new Ga4Dtos.ExpressionList(expressions), null, null);
    }

    private static Ga4Dtos.Filter match(String field, Ga4ReportFilter f) {
        return f.operator() == Ga4FilterOperator.IN_LIST
                ? new Ga4Dtos.Filter(field, null, new Ga4Dtos.InListFilter(f.values(), false))
                : new Ga4Dtos.Filter(field, new Ga4Dtos.StringFilter(f.operator().name(), f.values().getFirst(), false), null);
    }

    /**
     * {@code count} cohorts by first session, the newest one ending on the query's end date (weeks run Sunday to
     * Saturday, months are calendar months), each followed for {@code count} periods.
     */
    static Ga4Dtos.CohortSpec cohortSpec(Ga4ReportQuery q) {
        int n = q.cohort().count();
        Ga4CohortGranularity granularity = q.cohort().granularity();
        List<Ga4Dtos.Cohort> cohorts = new ArrayList<>();
        for (int k = n - 1; k >= 0; k--) {
            LocalDate start;
            LocalDate end;
            switch (granularity) {
                case DAILY -> {
                    start = q.to().minusDays(k);
                    end = start;
                }
                case WEEKLY -> {
                    end = q.to().with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY)).minusWeeks(k);
                    start = end.minusDays(6);
                }
                default -> {
                    start = q.to().withDayOfMonth(1).minusMonths(k);
                    end = start.with(TemporalAdjusters.lastDayOfMonth());
                    if (end.isAfter(q.to())) {
                        end = q.to();
                    }
                }
            }
            cohorts.add(new Ga4Dtos.Cohort(start.toString(), "firstSessionDate",
                    new Ga4Dtos.DateRange(start.toString(), end.toString())));
        }
        return new Ga4Dtos.CohortSpec(cohorts, new Ga4Dtos.CohortsRange(granularity.name(), 0, n - 1));
    }

    private static String cohortNth(Ga4CohortGranularity granularity) {
        return switch (granularity) {
            case DAILY -> "cohortNthDay";
            case WEEKLY -> "cohortNthWeek";
            case MONTHLY -> "cohortNthMonth";
        };
    }

    private Ga4ReportResult result(Ga4ReportQuery q, Ga4Dtos.FullReport current, Ga4Dtos.FullReport previous,
            Ga4Dtos.FullReport previousTotals) {
        List<String> dims = q.cohort() != null ? List.of("cohort", cohortNth(q.cohort().granularity())) : q.dimensionsOrEmpty();
        List<Ga4ReportResult.MetricHeader> headers = current.metricHeaders() == null
                ? q.metrics().stream().map(m -> new Ga4ReportResult.MetricHeader(m, null)).toList()
                : current.metricHeaders().stream().map(h -> new Ga4ReportResult.MetricHeader(h.name(), h.type())).toList();
        List<String> warnings = new ArrayList<>();
        boolean thresholded = flag(current, previous, m -> Boolean.TRUE.equals(m.subjectToThresholding()));
        boolean sampled = flag(current, previous, m -> m.samplingMetadatas() != null && !m.samplingMetadatas().isEmpty());
        boolean otherRow = flag(current, previous, m -> Boolean.TRUE.equals(m.dataLossFromOtherRow()));
        if (thresholded) {
            warnings.add("Google Analytics withheld some rows to protect user privacy (data thresholds).");
        }
        if (sampled) {
            warnings.add("Google Analytics sampled this report: values are estimates.");
        }
        if (otherRow) {
            warnings.add("Google Analytics grouped less frequent values into \"(other)\".");
        }
        String currency = current.metadata() == null ? null : current.metadata().currencyCode();
        return new Ga4ReportResult(dims, headers, part(current, dims.size(), q.cohort() != null ? null : q.from(),
                q.cohort() != null ? null : q.to()),
                previous == null ? null : withTotals(part(previous, dims.size(), q.compareFrom(), q.compareTo()),
                        previousTotals, q.metrics().size()), currency,
                new Ga4ReportResult.Quality(thresholded, sampled, otherRow), List.copyOf(warnings));
    }

    private static boolean flag(Ga4Dtos.FullReport a, Ga4Dtos.FullReport b, Function<Ga4Dtos.Metadata, Boolean> test) {
        return (a.metadata() != null && test.apply(a.metadata())) || (b != null && b.metadata() != null && test.apply(b.metadata()));
    }

    private static Ga4ReportResult.Part part(Ga4Dtos.FullReport report, int dimCount, LocalDate from, LocalDate to) {
        List<Ga4ReportResult.Row> rows = new ArrayList<>();
        if (report.rows() != null) {
            for (Ga4Dtos.Row row : report.rows()) {
                List<String> values = row.dimensionValues() == null ? List.of()
                        : row.dimensionValues().stream().limit(dimCount).map(Ga4Dtos.Value::value)
                                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
                rows.add(new Ga4ReportResult.Row(values, metricValues(row)));
            }
        }
        List<BigDecimal> totals = report.totals() == null || report.totals().isEmpty() ? null
                : metricValues(report.totals().getFirst());
        return new Ga4ReportResult.Part(from, to, rows, totals, report.rowCount() == null ? rows.size() : report.rowCount());
    }

    /**
     * The comparison part with the comparison range's own totals (a separate request without dimensions), when its
     * rows were limited to the current rows' values. No row means every metric was zero.
     */
    static Ga4ReportResult.Part withTotals(Ga4ReportResult.Part part, Ga4Dtos.FullReport totals, int metricCount) {
        if (totals == null) {
            return part;
        }
        List<BigDecimal> values = totals.rows() == null || totals.rows().isEmpty()
                ? new ArrayList<>(java.util.Collections.nCopies(metricCount, BigDecimal.ZERO))
                : metricValues(totals.rows().getFirst());
        return new Ga4ReportResult.Part(part.from(), part.to(), part.rows(), values, part.rowCount());
    }

    private static List<BigDecimal> metricValues(Ga4Dtos.Row row) {
        return row.metricValues() == null ? List.of()
                : row.metricValues().stream().map(v -> number(v.value())).collect(java.util.stream.Collectors.toList());
    }

    private static List<String> firstValues(Ga4Dtos.FullReport report) {
        List<String> values = new ArrayList<>();
        if (report.rows() != null) {
            for (Ga4Dtos.Row row : report.rows()) {
                if (row.dimensionValues() != null && !row.dimensionValues().isEmpty()) {
                    values.add(row.dimensionValues().getFirst().value());
                }
            }
        }
        return values;
    }

    private boolean thresholded(Ga4ReportQuery q) {
        return q.dimensionsOrEmpty().stream().anyMatch(THRESHOLDED::contains)
                || q.filtersOrEmpty().stream().flatMap(f -> f.fields().stream()).anyMatch(THRESHOLDED::contains);
    }

    /** Names must exist for the property (standard or custom); cohort tables use their own dimensions. */
    private static void validate(Ga4ReportQuery q, Set<String> dimensions, Set<String> metrics) {
        List<String> fields = new ArrayList<>(q.metrics());
        fields.addAll(q.dimensionsOrEmpty());
        q.filtersOrEmpty().forEach(f -> fields.addAll(f.fields()));
        if (q.orderBy() != null) {
            fields.add(q.orderBy());
        }
        for (String field : fields) {
            if (field == null || !NAME.matcher(field).matches()) {
                throw new UnprocessableException("ga4-report-invalid", "\"" + field + "\" is not a Google Analytics field name.");
            }
        }
        if (q.compareFrom() != null ^ q.compareTo() != null) {
            throw new UnprocessableException("ga4-report-invalid", "A comparison needs both compareFrom and compareTo.");
        }
        if (q.compares() && q.compareFrom().isAfter(q.compareTo())) {
            throw new UnprocessableException("ga4-report-invalid", "compareFrom must not be after compareTo.");
        }
        if (q.cohort() != null) {
            return;
        }
        if (!metrics.isEmpty()) {
            q.metrics().stream().filter(m -> !metrics.contains(m)).findFirst().ifPresent(m -> {
                throw new UnprocessableException("ga4-report-invalid", "This property has no metric \"" + m + "\".");
            });
        }
        if (!dimensions.isEmpty()) {
            List<String> dims = new ArrayList<>(q.dimensionsOrEmpty());
            q.filtersOrEmpty().forEach(f -> dims.addAll(f.fields()));
            dims.stream().filter(d -> !dimensions.contains(d)).findFirst().ifPresent(d -> {
                throw new UnprocessableException("ga4-report-invalid", "This property has no dimension \"" + d + "\".");
            });
        }
        if (q.orderBy() != null && !q.metrics().contains(q.orderBy()) && !q.dimensionsOrEmpty().contains(q.orderBy())) {
            throw new UnprocessableException("ga4-report-invalid", "orderBy must be one of the report's dimensions or metrics.");
        }
    }

    private static String cacheKey(PlatformAccount account, Ga4ReportQuery q) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(q.toString().getBytes(StandardCharsets.UTF_8));
            return account.getId() + ":" + HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // =============================================================================================================
    // Realtime
    // =============================================================================================================

    /**
     * One realtime report. {@code lastMinutes} limits it to the newest minutes (5 = minutes 0–4); with
     * {@code topMetric}, its first item (by that metric) is also read per minute for its card.
     */
    record RealtimeSpec(String key, List<String> dimensions, List<String> metrics, long limit, Integer lastMinutes,
            String topMetric) {
    }

    /** "Active users by …" dimensions Google's Realtime API has (it has no traffic sources). */
    static final Set<String> REALTIME_BREAKDOWNS = Set.of("country", "city", "deviceCategory", "platform", "streamName",
            "appVersion");

    /** Specs that are not breakdowns. */
    private static final Set<String> REALTIME_SUMMARIES = Set.of("totals", "last5", "minutes");

    /**
     * Totals, active users in the last 5 minutes and per minute; countries (the top card, and the "active users by"
     * card when it shows countries); the chosen breakdown; audiences; up to 250 pages and screens
     * (Realtime pages; the overview ranks them by views); events; key events; and the user property when asked for.
     */
    static List<RealtimeSpec> realtimeSpecs(String breakdown, String userProperty) {
        boolean byCountry = breakdown == null || breakdown.equals("country");
        List<RealtimeSpec> specs = new ArrayList<>(List.of(
                new RealtimeSpec("totals", List.of(), List.of("activeUsers", "screenPageViews", "eventCount", "keyEvents"), 1, null, null),
                new RealtimeSpec("last5", List.of(), List.of("activeUsers"), 1, 5, null),
                new RealtimeSpec("minutes", List.of("minutesAgo"), List.of("activeUsers"), 60, null, null),
                new RealtimeSpec("countries", List.of("country"), List.of("activeUsers"), 50, null,
                        byCountry ? "activeUsers" : null)));
        if (!byCountry) {
            specs.add(new RealtimeSpec("user", List.of(breakdown), List.of("activeUsers"), 50, null, "activeUsers"));
        }
        specs.add(new RealtimeSpec("audiences", List.of("audienceName"), List.of("activeUsers"), 50, null, "activeUsers"));
        specs.add(new RealtimeSpec("pages", List.of("unifiedScreenName"),
                List.of("activeUsers", "screenPageViews", "eventCount", "keyEvents"), 250, null, "screenPageViews"));
        specs.add(new RealtimeSpec("events", List.of("eventName"), List.of("eventCount"), 50, null, "eventCount"));
        specs.add(new RealtimeSpec("keyEvents", List.of("eventName"), List.of("keyEvents"), 50, null, "keyEvents"));
        if (userProperty != null) {
            specs.add(new RealtimeSpec("userProperty", List.of(userProperty), List.of("activeUsers"), 50, null, "activeUsers"));
        }
        return specs;
    }

    /** The default answer: countries for the "active users by" card, no user property. */
    static final List<RealtimeSpec> REALTIME = realtimeSpecs("country", null);

    @Override
    public Ga4RealtimeResponse realtime(UUID ownerUserId, UUID accountId, String breakdown, String userProperty) {
        PlatformAccount account = requireProperty(ownerUserId, accountId);
        String chosen = breakdown == null || breakdown.isBlank() ? "country" : breakdown;
        if (!REALTIME_BREAKDOWNS.contains(chosen)) {
            throw new UnprocessableException("ga4-report-invalid", "Realtime cannot show active users by \"" + chosen + "\".");
        }
        String property = userProperty == null || userProperty.isBlank() ? null : userProperty;
        if (property != null) {
            // Realtime reports user-scoped custom dimensions only (customUser:…), and only registered ones.
            Set<String> dimensions = names(catalog(ownerUserId, accountId).dimensions());
            if (!property.startsWith("customUser:") || !NAME.matcher(property).matches() || !dimensions.contains(property)) {
                throw new UnprocessableException("ga4-report-invalid",
                        "\"" + property + "\" is not a user-scoped custom dimension of this property.");
            }
        }
        List<RealtimeSpec> specs = realtimeSpecs(chosen, property);
        String cacheKey = account.getId() + "|" + chosen + "|" + (property == null ? "" : property);
        Instant now = clock.instant();
        Ga4RealtimeResponse recent = realtime.get(cacheKey);
        if (recent != null && recent.fetchedAt().plus(REALTIME_TTL).isAfter(now)) {
            return recent;
        }
        String propertyId = account.getExternalAccountId();
        SecretValue token = token(account);
        Map<String, Ga4Dtos.FullReport> reports = new LinkedHashMap<>();
        Map<String, Ga4Dtos.FullReport> topMinutes = new LinkedHashMap<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<String, Future<Ga4Dtos.FullReport>> futures = new LinkedHashMap<>();
            for (RealtimeSpec spec : specs) {
                Ga4Dtos.RealtimeRequest request = new Ga4Dtos.RealtimeRequest(
                        spec.dimensions().isEmpty() ? null : named(spec.dimensions()), named(spec.metrics()), spec.limit(),
                        null, spec.dimensions().isEmpty() ? null : spec.key().equals("minutes")
                                ? List.of(dimensionOrder("minutesAgo", false))
                                : List.of(new Ga4Dtos.Order(null, new Ga4Dtos.MetricOrderBy(spec.metrics().getFirst()), true)),
                        spec.lastMinutes() == null ? null : List.of(new Ga4Dtos.MinuteRange(spec.lastMinutes() - 1, 0)),
                        null);
                futures.put(spec.key(), executor.submit(() -> guard.call(propertyId, 0,
                        () -> api.runRealtimeReport(propertyId, request, token))));
            }
            for (Map.Entry<String, Future<Ga4Dtos.FullReport>> f : futures.entrySet()) {
                reports.put(f.getKey(), await(f.getValue()));
            }
            // Each card's first item per minute (its small chart). A failed one leaves that chart empty.
            Map<String, Future<Ga4Dtos.FullReport>> minuteFutures = new LinkedHashMap<>();
            for (RealtimeSpec spec : specs) {
                String top = spec.topMetric() == null ? null : topValue(spec, reports.get(spec.key()));
                if (top == null) {
                    continue;
                }
                Ga4Dtos.RealtimeRequest request = new Ga4Dtos.RealtimeRequest(named(List.of("minutesAgo")),
                        named(List.of(spec.topMetric())), 60L, null, List.of(dimensionOrder("minutesAgo", false)), null,
                        new Ga4Dtos.FilterExpression(null, null, new Ga4Dtos.Filter(spec.dimensions().getFirst(),
                                new Ga4Dtos.StringFilter("EXACT", top, true), null)));
                minuteFutures.put(spec.key(), executor.submit(() -> guard.call(propertyId, 0,
                        () -> api.runRealtimeReport(propertyId, request, token))));
            }
            for (Map.Entry<String, Future<Ga4Dtos.FullReport>> f : minuteFutures.entrySet()) {
                try {
                    topMinutes.put(f.getKey(), f.getValue().get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    log.debug("Realtime per-minute report {} failed: {}", f.getKey(), e.getCause().getClass().getSimpleName());
                }
            }
        }
        Ga4RealtimeResponse response = realtimeResponse(now, specs, reports, topMinutes);
        realtime.put(cacheKey, response);
        return response;
    }

    /** The first item of a breakdown by the card's metric (pages: the most viewed). */
    static String topValue(RealtimeSpec spec, Ga4Dtos.FullReport report) {
        if (report == null || report.rows() == null) {
            return null;
        }
        int index = spec.metrics().indexOf(spec.topMetric());
        String best = null;
        BigDecimal max = BigDecimal.ZERO;
        for (Ga4Dtos.Row row : report.rows()) {
            if (row.dimensionValues() == null || row.dimensionValues().isEmpty()) {
                continue;
            }
            List<BigDecimal> values = metricValues(row);
            BigDecimal v = index >= 0 && index < values.size() ? values.get(index) : null;
            if (v != null && v.compareTo(max) > 0) {
                max = v;
                best = row.dimensionValues().getFirst().value();
            }
        }
        return best;
    }

    private Ga4Dtos.FullReport await(Future<Ga4Dtos.FullReport> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ga4-unavailable",
                    "The realtime report was interrupted. Try again.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof PlatformApiException platform) {
                throw Ga4Errors.toProblem(platform, clock);
            }
            if (e.getCause() instanceof ApiException problem) {
                throw problem;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    static Ga4RealtimeResponse realtimeResponse(Instant now, Map<String, Ga4Dtos.FullReport> reports) {
        return realtimeResponse(now, REALTIME, reports, Map.of());
    }

    private static final Ga4Dtos.FullReport NO_ROWS = new Ga4Dtos.FullReport(null, null, null, null, 0, null);

    /**
     * Totals (zero, not unknown, when nobody is active), "activeUsersLast5Minutes" among them, active users per minute,
     * and one breakdown per remaining spec. A report missing from {@code reports} reads as no rows.
     */
    static Ga4RealtimeResponse realtimeResponse(Instant now, List<RealtimeSpec> specs, Map<String, Ga4Dtos.FullReport> reports,
            Map<String, Ga4Dtos.FullReport> topMinutes) {
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        Ga4Dtos.FullReport sums = reports.getOrDefault("totals", NO_ROWS);
        List<String> totalMetrics = REALTIME.getFirst().metrics();
        List<BigDecimal> totalValues = sums.rows() == null || sums.rows().isEmpty() ? List.of() : metricValues(sums.rows().getFirst());
        for (int i = 0; i < totalMetrics.size(); i++) {
            // No row means nobody is active: zero, not unknown.
            totals.put(totalMetrics.get(i), i < totalValues.size() && totalValues.get(i) != null ? totalValues.get(i) : BigDecimal.ZERO);
        }
        Ga4Dtos.FullReport last5 = reports.getOrDefault("last5", NO_ROWS);
        List<BigDecimal> last5Values = last5.rows() == null || last5.rows().isEmpty() ? List.of() : metricValues(last5.rows().getFirst());
        totals.put("activeUsersLast5Minutes", !last5Values.isEmpty() && last5Values.getFirst() != null ? last5Values.getFirst() : BigDecimal.ZERO);
        List<Ga4RealtimeResponse.Minute> minutes = new ArrayList<>();
        Ga4Dtos.FullReport perMinute = reports.getOrDefault("minutes", NO_ROWS);
        if (perMinute.rows() != null) {
            for (Ga4Dtos.Row row : perMinute.rows()) {
                if (row.dimensionValues() == null || row.dimensionValues().isEmpty() || metricValues(row).isEmpty()) {
                    continue;
                }
                BigDecimal minute = number(row.dimensionValues().getFirst().value());
                if (minute != null) {
                    minutes.add(new Ga4RealtimeResponse.Minute(minute.intValue(), metricValues(row).getFirst()));
                }
            }
        }
        List<Ga4RealtimeResponse.Breakdown> breakdowns = new ArrayList<>();
        boolean thresholded = false;
        for (RealtimeSpec spec : specs) {
            if (REALTIME_SUMMARIES.contains(spec.key())) {
                continue;
            }
            Ga4Dtos.FullReport report = reports.getOrDefault(spec.key(), NO_ROWS);
            thresholded |= report.metadata() != null && Boolean.TRUE.equals(report.metadata().subjectToThresholding());
            List<Ga4RealtimeResponse.Row> rows = report.rows() == null ? List.of() : report.rows().stream()
                    .filter(r -> r.dimensionValues() != null && !r.dimensionValues().isEmpty())
                    .map(r -> new Ga4RealtimeResponse.Row(r.dimensionValues().getFirst().value(), metricValues(r)))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            List<Ga4RealtimeResponse.MinuteValue> topPerMinute = new ArrayList<>();
            Ga4Dtos.FullReport topReport = topMinutes.get(spec.key());
            if (topReport != null && topReport.rows() != null) {
                for (Ga4Dtos.Row row : topReport.rows()) {
                    BigDecimal minute = row.dimensionValues() == null || row.dimensionValues().isEmpty() ? null
                            : number(row.dimensionValues().getFirst().value());
                    List<BigDecimal> values = metricValues(row);
                    if (minute != null && !values.isEmpty() && values.getFirst() != null) {
                        topPerMinute.add(new Ga4RealtimeResponse.MinuteValue(minute.intValue(), values.getFirst()));
                    }
                }
            }
            breakdowns.add(new Ga4RealtimeResponse.Breakdown(spec.key(), spec.dimensions().getFirst(), spec.metrics(), rows,
                    spec.topMetric(), topPerMinute));
        }
        return new Ga4RealtimeResponse(now, totals, minutes, breakdowns, thresholded);
    }

    // =============================================================================================================
    // Helpers
    // =============================================================================================================

    private PlatformAccount requireProperty(UUID ownerUserId, UUID accountId) {
        PlatformAccount account = accountService.requireOwned(ownerUserId, accountId);
        if (account.getPlatform() != PlatformCode.GOOGLE_ANALYTICS || account.isRemoved()) {
            throw new NotFoundException("GA4 reports are only available for connected Google Analytics properties.");
        }
        if (account.getAccessMode() != AccessMode.AUTHORIZED) {
            throw new ConflictException("ga4-not-authorized", "GA4 reports need the property owner's Google sign-in.");
        }
        if (account.getStatus() == AccountStatus.NEEDS_REAUTH) {
            throw new ApiException(HttpStatus.CONFLICT, "account-needs-reauth",
                    "Google Analytics needs to be reconnected before its reports can be read.");
        }
        if (account.getStatus() == AccountStatus.PERMISSION_MISSING) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ga4-permission",
                    "The connected Google account is missing the analytics.readonly permission.");
        }
        return account;
    }

    private SecretValue token(PlatformAccount account) {
        return live(() -> accountService.toContext(account).requireCredentials().accessToken());
    }

    /** A Google Analytics call whose failure is the answer (mapped to a problem response). */
    private <T> T live(Supplier<T> call) {
        try {
            return call.get();
        } catch (PlatformApiException e) {
            throw Ga4Errors.toProblem(e, clock);
        }
    }

    /** A catalog part the page can do without: its failure becomes a warning. */
    private <T> T optional(List<String> warnings, String what, Supplier<T> call) {
        try {
            return call.get();
        } catch (PlatformApiException | ApiException e) {
            log.debug("GA4 {} unavailable: {}", what, e.getClass().getSimpleName());
            warnings.add("Google Analytics did not return the " + what + ".");
            return null;
        }
    }

    private <T> T cached(String cacheName, String key, Class<T> type, Supplier<T> load) {
        Cache cache = cacheManager.getCache(cacheName);
        T hit = cache == null ? null : cache.get(key, type);
        if (hit != null) {
            return hit;
        }
        T value = load.get();
        if (cache != null && value != null) {
            cache.put(key, value);
        }
        return value;
    }

    private static Set<String> names(List<Ga4CatalogResponse.Field> fields) {
        Set<String> names = new java.util.HashSet<>();
        fields.forEach(f -> names.add(f.apiName()));
        return names;
    }

    private static List<Ga4Dtos.Named> named(List<String> names) {
        return names.stream().map(Ga4Dtos.Named::new).toList();
    }

    static BigDecimal number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
