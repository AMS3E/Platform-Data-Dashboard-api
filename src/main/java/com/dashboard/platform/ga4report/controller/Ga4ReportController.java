package com.dashboard.platform.ga4report.controller;

import com.dashboard.platform.ga4report.dto.request.Ga4ReportBatchRequest;
import com.dashboard.platform.ga4report.dto.response.Ga4CatalogResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4RealtimeResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4ReportBatchResponse;
import com.dashboard.platform.ga4report.service.Ga4ReportService;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Live Google Analytics 4 reports of a connected property (Data API and Admin API, cached). */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('analytics:read')")
@Tag(name = "GA4 reports")
public class Ga4ReportController {

    private final Ga4ReportService ga4ReportService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/accounts/{id}/ga4/catalog")
    @Operation(summary = "The property's settings, data streams, key events, dimensions and metrics, and which reports have data")
    public Ga4CatalogResponse catalog(@PathVariable UUID id) {
        return ga4ReportService.catalog(currentUserProvider.requireUserId(), id);
    }

    @PostMapping("/api/accounts/{id}/ga4/reports")
    @Operation(summary = "Up to five live GA4 reports (dimensions, metrics, date range and comparison, filters, order, paging, cohorts)")
    public Ga4ReportBatchResponse reports(@PathVariable UUID id, @Valid @RequestBody Ga4ReportBatchRequest request) {
        return ga4ReportService.reports(currentUserProvider.requireUserId(), id, request);
    }

    @GetMapping("/api/accounts/{id}/ga4/realtime")
    @Operation(summary = "The property's last 30 minutes: active users (and in the last 5 minutes) per minute, countries with codes, active users by a chosen dimension, audiences, pages, events, key events and optionally a user property, each card with its first item per minute")
    public Ga4RealtimeResponse realtime(@PathVariable UUID id,
            @RequestParam(required = false) @Size(max = 40) String breakdown,
            @RequestParam(required = false) @Size(max = 100) String userProperty) {
        return ga4ReportService.realtime(currentUserProvider.requireUserId(), id, breakdown, userProperty);
    }
}
