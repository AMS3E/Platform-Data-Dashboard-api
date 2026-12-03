package com.dashboard.platform.ga4report.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.ga4report.dto.Ga4CohortGranularity;
import com.dashboard.platform.ga4report.dto.Ga4FilterOperator;
import com.dashboard.platform.ga4report.dto.request.Ga4CohortRequest;
import com.dashboard.platform.ga4report.dto.request.Ga4ReportFilter;
import com.dashboard.platform.ga4report.dto.request.Ga4ReportQuery;
import com.dashboard.platform.ga4report.dto.response.Ga4RealtimeResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4ReportResult;
import com.dashboard.platform.integration.ga4.dto.Ga4Dtos;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** How report queries become Data API requests, and how realtime answers are read. No Google calls. */
class Ga4ReportServiceImplTest {

    private final Ga4ReportServiceImpl service = new Ga4ReportServiceImpl(null, null, null, null,
            Clock.fixed(Instant.parse("2026-12-02T03:00:00Z"), ZoneOffset.UTC));

    private static Ga4ReportQuery query(List<String> dims, List<String> metrics, List<Ga4ReportFilter> filters,
            String orderBy, Integer limit, Integer offset, Ga4CohortRequest cohort) {
        return new Ga4ReportQuery(dims, metrics, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"),
                LocalDate.parse("2026-10-02"), LocalDate.parse("2026-10-31"), filters, orderBy, null, limit, offset, cohort);
    }

    private static Ga4Dtos.Row row(String dim, String... metrics) {
        return new Ga4Dtos.Row(List.of(new Ga4Dtos.Value(dim)),
                java.util.Arrays.stream(metrics).map(Ga4Dtos.Value::new).toList());
    }

    @Test
    void theCurrentRangeIsPagedOrderedAndTotalled() {
        Ga4ReportQuery q = query(List.of("country"), List.of("activeUsers", "sessions"),
                List.of(new Ga4ReportFilter("country", Ga4FilterOperator.EXACT, List.of("(not set)"), true)), null, 25, 50, null);
        Ga4Dtos.ReportRequest request = service.request(q, null);
        assertThat(request.dateRanges()).containsExactly(new Ga4Dtos.NamedRange("2026-11-01", "2026-11-30", null));
        assertThat(request.limit()).isEqualTo(25);
        assertThat(request.offset()).isEqualTo(50);
        assertThat(request.metricAggregations()).containsExactly("TOTAL");
        // Largest first metric first, and the excluded value as a NOT expression.
        assertThat(request.orderBys().getFirst().metric().metricName()).isEqualTo("activeUsers");
        assertThat(request.orderBys().getFirst().desc()).isTrue();
        assertThat(request.dimensionFilter().notExpression().filter().stringFilter().matchType()).isEqualTo("EXACT");
    }

    @Test
    void aSearchCanMatchInAnyOfSeveralFields() {
        // An id searched in page titles also looks in the page paths: one OR group of the two fields.
        Ga4ReportQuery q = query(List.of("unifiedScreenName"), List.of("screenPageViews"),
                List.of(new Ga4ReportFilter("unifiedScreenName", Ga4FilterOperator.CONTAINS, List.of("1339609"), null,
                        List.of("unifiedPagePathScreen"))), null, 25, null, null);
        Ga4Dtos.FilterExpression filter = service.request(q, null).dimensionFilter();
        assertThat(filter.orGroup().expressions()).extracting(e -> e.filter().fieldName())
                .containsExactly("unifiedScreenName", "unifiedPagePathScreen");
        assertThat(filter.orGroup().expressions()).allSatisfy(e -> {
            assertThat(e.filter().stringFilter().matchType()).isEqualTo("CONTAINS");
            assertThat(e.filter().stringFilter().value()).isEqualTo("1339609");
        });
        // Excluded: neither field may match.
        Ga4ReportQuery excluded = query(List.of("unifiedScreenName"), List.of("screenPageViews"),
                List.of(new Ga4ReportFilter("unifiedScreenName", Ga4FilterOperator.CONTAINS, List.of("test"), true,
                        List.of("unifiedPagePathScreen"))), null, 25, null, null);
        assertThat(service.request(excluded, null).dimensionFilter().notExpression().orGroup().expressions()).hasSize(2);
    }

    @Test
    void aComparisonOfOneDimensionAsksOnlyForTheCurrentRowsValues() {
        Ga4ReportQuery q = query(List.of("country"), List.of("activeUsers"), List.of(), null, 2, 40, null);
        Ga4Dtos.FullReport current = new Ga4Dtos.FullReport(null, null, List.of(row("Cambodia", "900"), row("Thailand", "120")),
                null, 25, null);
        Ga4Dtos.ReportRequest previous = service.request(q, current);
        assertThat(previous.dateRanges()).containsExactly(new Ga4Dtos.NamedRange("2026-10-02", "2026-10-31", null));
        assertThat(previous.offset()).isNull();
        assertThat(previous.limit()).isEqualTo(2);
        assertThat(previous.dimensionFilter().filter().inListFilter().values()).containsExactly("Cambodia", "Thailand");
    }

    @Test
    void aComparisonLimitedToTheCurrentRowsAsksForTheComparisonRangesOwnTotals() {
        Ga4ReportQuery q = query(List.of("country"), List.of("activeUsers"),
                List.of(new Ga4ReportFilter("country", Ga4FilterOperator.EXACT, List.of("(not set)"), true)), null, 2, null, null);
        Ga4Dtos.FullReport current = new Ga4Dtos.FullReport(null, null, List.of(row("Cambodia", "900")), null, 25, null);
        assertThat(Ga4ReportServiceImpl.limitedToCurrentRows(q, current)).isTrue();
        Ga4Dtos.ReportRequest totals = service.request(Ga4ReportServiceImpl.comparisonTotals(q), null);
        assertThat(totals.dateRanges()).containsExactly(new Ga4Dtos.NamedRange("2026-10-02", "2026-10-31", null));
        assertThat(totals.dimensions()).isNull();
        assertThat(totals.dimensionFilter().notExpression().filter().fieldName()).isEqualTo("country");
        // Every metric zero: Google returns no row.
        Ga4ReportResult.Part part = new Ga4ReportResult.Part(LocalDate.parse("2026-10-02"), LocalDate.parse("2026-10-31"),
                List.of(), List.of(BigDecimal.valueOf(5)), 1);
        assertThat(Ga4ReportServiceImpl.withTotals(part, new Ga4Dtos.FullReport(null, null, null, null, 0, null), 1).totals())
                .containsExactly(BigDecimal.ZERO);
        // Time series and several dimensions keep their own totals.
        assertThat(Ga4ReportServiceImpl.limitedToCurrentRows(query(List.of("date"), List.of("activeUsers"), null, null, 10, null, null), current)).isFalse();
        assertThat(Ga4ReportServiceImpl.limitedToCurrentRows(query(List.of("country", "city"), List.of("activeUsers"), null, null, 10, null, null), current)).isFalse();
    }

    @Test
    void aTimeSeriesComparisonKeepsItsOwnDaysInDateOrder() {
        Ga4ReportQuery q = query(List.of("date"), List.of("activeUsers"), List.of(), null, 1000, null, null);
        Ga4Dtos.FullReport current = new Ga4Dtos.FullReport(null, null, List.of(row("20261101", "5")), null, 30, null);
        Ga4Dtos.ReportRequest previous = service.request(q, current);
        assertThat(previous.dimensionFilter()).isNull();
        assertThat(previous.limit()).isEqualTo(1000);
        assertThat(previous.orderBys().getFirst().dimension().dimensionName()).isEqualTo("date");
        assertThat(previous.orderBys().getFirst().desc()).isFalse();
    }

    @Test
    void weeklyCohortsRunSundayToSaturdayAndEndOnTheReportsLastWeek() {
        // 2026-11-30 is a Monday: the newest complete week is Sunday Nov 22 – Saturday Nov 28.
        Ga4ReportQuery q = query(null, List.of("cohortActiveUsers", "cohortTotalUsers"), null, null, null, null,
                new Ga4CohortRequest(Ga4CohortGranularity.WEEKLY, 3));
        Ga4Dtos.ReportRequest request = service.request(q, null);
        assertThat(request.dateRanges()).isNull();
        assertThat(request.dimensions()).extracting(Ga4Dtos.Named::name).containsExactly("cohort", "cohortNthWeek");
        assertThat(request.cohortSpec().cohorts()).extracting(c -> c.dateRange().startDate() + "/" + c.dateRange().endDate())
                .containsExactly("2026-11-08/2026-11-14", "2026-11-15/2026-11-21", "2026-11-22/2026-11-28");
        assertThat(request.cohortSpec().cohortsRange()).isEqualTo(new Ga4Dtos.CohortsRange("WEEKLY", 0, 2));
    }

    @Test
    void realtimeWithNobodyActiveReadsAsZeroNotUnknown() {
        Map<String, Ga4Dtos.FullReport> reports = new LinkedHashMap<>();
        Ga4Dtos.FullReport empty = new Ga4Dtos.FullReport(null, null, null, null, 0, null);
        reports.put("totals", empty);
        reports.put("minutes", new Ga4Dtos.FullReport(null, null, List.of(row("0", "3"), row("5", "1")), null, 2, null));
        for (String key : List.of("countries", "cities", "devices", "pages", "events")) {
            reports.put(key, empty);
        }
        reports.put("countries", new Ga4Dtos.FullReport(null, null, List.of(row("Cambodia", "4")), null, 1, null));
        Ga4RealtimeResponse response = Ga4ReportServiceImpl.realtimeResponse(Instant.parse("2026-12-02T03:00:00Z"), reports);
        assertThat(response.totals()).containsEntry("activeUsers", BigDecimal.ZERO);
        assertThat(response.perMinute()).extracting(Ga4RealtimeResponse.Minute::minutesAgo).containsExactly(0, 5);
        assertThat(response.breakdowns().getFirst().rows().getFirst().value()).isEqualTo("Cambodia");
    }
}
