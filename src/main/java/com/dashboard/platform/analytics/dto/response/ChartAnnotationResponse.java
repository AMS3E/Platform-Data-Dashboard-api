package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import java.time.LocalDate;

public record ChartAnnotationResponse(LocalDate date, PlatformCode platform, String label) {
}
