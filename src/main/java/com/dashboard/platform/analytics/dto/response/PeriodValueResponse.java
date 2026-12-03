package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.QualityFlag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/**
 * A range value. {@code coverage} is the share of days in the range that have stored data (1.0 = complete).
 */
public record PeriodValueResponse(LocalDate from, LocalDate to, BigDecimal value, double coverage,
        Set<QualityFlag> flags) {
}
