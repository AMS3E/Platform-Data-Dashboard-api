package com.dashboard.platform.ga4report.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Up to five reports of one property, answered together (one Google Analytics batch request). */
public record Ga4ReportBatchRequest(@NotEmpty @Size(max = 5) List<@Valid Ga4ReportQuery> reports) {
}
