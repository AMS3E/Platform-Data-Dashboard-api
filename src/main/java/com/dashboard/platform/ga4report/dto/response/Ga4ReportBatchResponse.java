package com.dashboard.platform.ga4report.dto.response;

import java.util.List;

/** The reports of a batch, in the order they were asked for. */
public record Ga4ReportBatchResponse(List<Ga4ReportResult> reports) {
}
