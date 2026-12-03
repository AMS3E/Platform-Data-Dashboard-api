package com.dashboard.platform.ga4report.dto.response;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One GA4 report as Google Analytics returned it. {@code previous} holds the comparison range: for a time dimension
 * (date, week, month…) its own rows, aligned by position; otherwise the same dimension values as {@code current}
 * where they exist. Metric values are null when Google returned none.
 */
public record Ga4ReportResult(
        List<String> dimensions,
        List<MetricHeader> metrics,
        Part current,
        Part previous,
        String currencyCode,
        Quality quality,
        List<String> warnings) implements Serializable {

    public record MetricHeader(String name, String type) implements Serializable {
    }

    public record Part(LocalDate from, LocalDate to, List<Row> rows, List<BigDecimal> totals, int rowCount)
            implements Serializable {
    }

    public record Row(List<String> dimensionValues, List<BigDecimal> metricValues) implements Serializable {
    }

    /** Google applied a privacy threshold, sampled the data or grouped rows into "(other)". */
    public record Quality(boolean thresholded, boolean sampled, boolean otherRow) implements Serializable {
    }
}
