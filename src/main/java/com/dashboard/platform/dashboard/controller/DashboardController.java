package com.dashboard.platform.dashboard.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.analytics.dto.request.ComparisonQueryRequest;
import com.dashboard.platform.dashboard.dto.response.OverviewResponse;
import com.dashboard.platform.dashboard.service.DashboardService;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "Analytics")
public class DashboardController {

    private final DashboardService dashboardService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/analytics/overview")
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Headline KPIs per platform and account with period comparison (never summed across platforms)")
    public OverviewResponse overview(@Valid @ParameterObject @ModelAttribute ComparisonQueryRequest request) {
        return dashboardService.overview(currentUserProvider.requireUserId(), request);
    }
}
