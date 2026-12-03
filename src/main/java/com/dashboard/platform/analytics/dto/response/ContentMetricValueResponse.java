package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.QualityFlag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

public record ContentMetricValueResponse(BigDecimal value, LocalDate asOf, Set<QualityFlag> flags) {
}
