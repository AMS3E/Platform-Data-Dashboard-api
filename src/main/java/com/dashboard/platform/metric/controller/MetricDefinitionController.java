package com.dashboard.platform.metric.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.common.response.ItemsResponse;
import com.dashboard.platform.metric.dto.request.MetricDefinitionSearchRequest;
import com.dashboard.platform.metric.dto.response.MetricDefinitionResponse;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/metric-definitions")
@RequiredArgsConstructor
@Tag(name = "Analytics")
public class MetricDefinitionController {

    private final MetricDefinitionService metricDefinitionService;

    @GetMapping
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Metric definitions: meaning, unit, aggregation rule, periods and access requirement")
    public ItemsResponse<MetricDefinitionResponse> list(@ParameterObject @ModelAttribute MetricDefinitionSearchRequest request) {
        return new ItemsResponse<>(metricDefinitionService.list(request));
    }
}
