package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.QualityFlag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/** One chart point; {@code value} is null (never 0) when no data exists for the bucket. */
public record SeriesPointResponse(LocalDate periodStart, LocalDate periodEnd, BigDecimal value, Set<QualityFlag> flags) {
}
