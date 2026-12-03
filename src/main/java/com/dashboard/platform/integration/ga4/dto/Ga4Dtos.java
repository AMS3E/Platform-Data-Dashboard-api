package com.dashboard.platform.integration.ga4.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Google Analytics Admin API v1beta and Data API v1beta shapes used by the GA4 integration. */
public final class Ga4Dtos {

    private Ga4Dtos() {
    }

    // ---- Admin API ---------------------------------------------------------------------------------------------

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountSummaries(List<AccountSummary> accountSummaries, String nextPageToken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountSummary(String name, String account, String displayName, List<PropertySummary> propertySummaries) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PropertySummary(String property, String displayName, String propertyType, String parent) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Property(String name, String displayName, String timeZone, String currencyCode, String propertyType) {
    }

    // ---- Data API runReport ------------------------------------------------------------------------------------

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunReportRequest(List<DateRange> dateRanges, List<Named> dimensions, List<Named> metrics,
            List<OrderBy> orderBys, Long limit, Boolean keepEmptyRows, Boolean returnPropertyQuota) {
    }

    public record DateRange(String startDate, String endDate) {
    }

    public record Named(String name) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrderBy(MetricOrderBy metric, Boolean desc) {
    }

    public record MetricOrderBy(String metricName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RunReportResponse(List<Header> dimensionHeaders, List<Header> metricHeaders, List<Row> rows,
            Integer rowCount, Metadata metadata) {

        public int dimensionIndex(String name) {
            return indexOf(dimensionHeaders, name);
        }

        public int metricIndex(String name) {
            return indexOf(metricHeaders, name);
        }

        private static int indexOf(List<Header> headers, String name) {
            if (headers == null) {
                return -1;
            }
            for (int i = 0; i < headers.size(); i++) {
                if (name.equals(headers.get(i).name())) {
                    return i;
                }
            }
            return -1;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Header(String name, String type) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Row(List<Value> dimensionValues, List<Value> metricValues) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Value(String value) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Metadata(Boolean subjectToThresholding, Boolean dataLossFromOtherRow, List<Object> samplingMetadatas,
            String timeZone, String currencyCode) {
    }

    // ---- Data API: report engine (filters, offset, ordering, totals, cohorts, batch, realtime) ------------------

    /** A runReport request with every option the report engine uses; null fields are left out. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReportRequest(List<NamedRange> dateRanges, List<Named> dimensions, List<Named> metrics,
            FilterExpression dimensionFilter, Long offset, Long limit, List<String> metricAggregations,
            List<Order> orderBys, CohortSpec cohortSpec) {
    }

    /** A date range with a name: with several ranges, the response tells rows apart by the "dateRange" dimension. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record NamedRange(String startDate, String endDate, String name) {
    }

    /** Exactly one of andGroup, orGroup, notExpression or filter is set. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FilterExpression(ExpressionList andGroup, ExpressionList orGroup, FilterExpression notExpression,
            Filter filter) {

        public FilterExpression(ExpressionList andGroup, FilterExpression notExpression, Filter filter) {
            this(andGroup, null, notExpression, filter);
        }
    }

    public record ExpressionList(List<FilterExpression> expressions) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Filter(String fieldName, StringFilter stringFilter, InListFilter inListFilter) {
    }

    public record StringFilter(String matchType, String value, boolean caseSensitive) {
    }

    public record InListFilter(List<String> values, boolean caseSensitive) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Order(DimensionOrder dimension, MetricOrderBy metric, Boolean desc) {
    }

    public record DimensionOrder(String dimensionName, String orderType) {
    }

    public record CohortSpec(List<Cohort> cohorts, CohortsRange cohortsRange) {
    }

    public record Cohort(String name, String dimension, DateRange dateRange) {
    }

    public record CohortsRange(String granularity, int startOffset, int endOffset) {
    }

    public record BatchRequest(List<ReportRequest> requests) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BatchResponse(List<FullReport> reports) {
    }

    /** A report response with its totals (runReport, batchRunReports and runRealtimeReport share this shape). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FullReport(List<Header> dimensionHeaders, List<Header> metricHeaders, List<Row> rows,
            List<Row> totals, Integer rowCount, Metadata metadata) {
    }

    /** runRealtimeReport: the last 30 minutes (60 for 360 properties). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RealtimeRequest(List<Named> dimensions, List<Named> metrics, Long limit,
            List<String> metricAggregations, List<Order> orderBys, List<MinuteRange> minuteRanges,
            FilterExpression dimensionFilter) {

        public RealtimeRequest(List<Named> dimensions, List<Named> metrics, Long limit, List<String> metricAggregations,
                List<Order> orderBys) {
            this(dimensions, metrics, limit, metricAggregations, orderBys, null, null);
        }
    }

    /** Minutes before now, both inclusive (0 = this minute); without one, a realtime report covers 30 minutes. */
    public record MinuteRange(Integer startMinutesAgo, Integer endMinutesAgo) {
    }

    /** getMetadata: the property's dimensions and metrics, custom definitions included. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MetadataResponse(List<DimensionMeta> dimensions, List<MetricMeta> metrics) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DimensionMeta(String apiName, String uiName, String description, String category,
            Boolean customDefinition) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MetricMeta(String apiName, String uiName, String description, String type, String category,
            Boolean customDefinition) {
    }

    // ---- Admin API: data streams and key events ----------------------------------------------------------------

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DataStreams(List<DataStream> dataStreams, String nextPageToken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DataStream(String name, String type, String displayName, WebStreamData webStreamData,
            AndroidStreamData androidAppStreamData, IosStreamData iosAppStreamData) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebStreamData(String measurementId, String defaultUri) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AndroidStreamData(String packageName) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IosStreamData(String bundleId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KeyEvents(List<KeyEvent> keyEvents, String nextPageToken) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KeyEvent(String name, String eventName, Boolean custom) {
    }
}
