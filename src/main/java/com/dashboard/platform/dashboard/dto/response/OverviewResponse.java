package com.dashboard.platform.dashboard.dto.response;

import com.dashboard.platform.analytics.dto.CompareMode;
import java.time.LocalDate;
import java.util.List;

public record OverviewResponse(LocalDate from, LocalDate to, CompareMode compare,
        List<PlatformOverviewResponse> platforms) {
}
