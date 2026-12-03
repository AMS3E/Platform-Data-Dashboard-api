package com.dashboard.platform.dashboard.service;

import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.dashboard.dto.response.OverviewResponse;
import java.util.UUID;

/** Composes the overview: headline KPIs per platform and account, with period comparison. */
public interface DashboardService {

    OverviewResponse overview(UUID ownerUserId, ComparisonQueryRequest request);
}
