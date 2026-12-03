package com.dashboard.platform.dashboard.dto.response;

import com.dashboard.platform.analytics.dto.response.ComparisonResponse;
import com.dashboard.platform.common.domain.PlatformCode;
import java.util.List;

/** Headline KPIs of one platform, per account (platforms are never summed together). */
public record PlatformOverviewResponse(PlatformCode platform, int accountCount, List<ComparisonResponse> kpis) {
}
