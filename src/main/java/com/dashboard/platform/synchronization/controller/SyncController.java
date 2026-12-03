package com.dashboard.platform.synchronization.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.security.CurrentUserProvider;
import com.dashboard.platform.synchronization.dto.request.BulkSyncRequest;
import com.dashboard.platform.synchronization.dto.request.SyncJobSearchRequest;
import com.dashboard.platform.synchronization.dto.response.BulkSyncResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobDetailResponse;
import com.dashboard.platform.synchronization.dto.response.SyncJobResponse;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "Synchronisation")
public class SyncController {

    private final PlatformSyncService syncService;
    private final CurrentUserProvider currentUserProvider;

    @PostMapping("/api/accounts/{id}/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('sync:run')")
    @Operation(summary = "Queue a manual synchronisation (409 sync-already-running if one is active)")
    public SyncJobResponse trigger(@PathVariable UUID id) {
        return syncService.triggerManual(currentUserProvider.requireUserId(), id);
    }

    @PostMapping("/api/accounts/{id}/statistics/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('sync:run')")
    @Operation(summary = "Queue a refresh of the current statistics of one account and its content (YouTube: channel "
            + "counts, then every video's views, likes, comments and details from the Data API) without its analytics. "
            + "409 sync-already-running if a job is active, 409 platform-token-expired if it needs re-authorization, "
            + "400 statistics-not-separate for platforms that read statistics with their analytics")
    public SyncJobResponse refreshAccountStatistics(@PathVariable UUID id) {
        return syncService.triggerContentStatistics(currentUserProvider.requireUserId(), id);
    }

    @PostMapping("/api/accounts/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('sync:run')")
    @Operation(summary = "Queue a manual synchronisation of the caller's accounts: all of them, those of some platforms, "
            + "or the ones listed in the optional body (at most 500 ids; unknown, removed or other users' ids are "
            + "ignored). Accounts that need re-authorization or already have a job are counted, not failed")
    public BulkSyncResponse triggerAll(
            @Parameter(description = "Limit to these platforms (default: all)")
            @RequestParam(name = "platform", required = false) Set<PlatformCode> platforms,
            @Valid @RequestBody(required = false) BulkSyncRequest request) {
        return syncService.triggerManualForOwner(currentUserProvider.requireUserId(), platforms,
                request == null ? null : request.accountIds());
    }

    @PostMapping("/api/accounts/statistics/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('sync:run')")
    @Operation(summary = "Refresh the current statistics (subscribers, lifetime views, videos, name, avatar) of the "
            + "caller's accounts that read them separately (YouTube) and are older than pdd.sync.statistics-min-age; "
            + "called when the dashboard opens. Jobs are queued; nothing is fetched during the request. Accounts with "
            + "fresh statistics count as requested but not queued")
    public BulkSyncResponse refreshStatistics(
            @Parameter(description = "Limit to these platforms (default: all)")
            @RequestParam(name = "platform", required = false) Set<PlatformCode> platforms) {
        return syncService.refreshStatistics(currentUserProvider.requireUserId(), platforms);
    }

    @PostMapping("/api/platform-connections/{id}/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('sync:run')")
    @Operation(summary = "Queue a manual synchronisation of every account added through one connection "
            + "(one platform sign-in, for example one Google account)")
    public BulkSyncResponse triggerConnection(@PathVariable UUID id) {
        return syncService.triggerManualForConnection(currentUserProvider.requireUserId(), id);
    }

    @GetMapping("/api/sync-jobs")
    @PreAuthorize("hasAuthority('sync:read')")
    @Operation(summary = "Synchronisation history (newest first)")
    public PageResponse<SyncJobResponse> list(@ParameterObject @ModelAttribute SyncJobSearchRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return syncService.list(currentUserProvider.require(), request, pageable);
    }

    @GetMapping("/api/sync-jobs/{id}")
    @PreAuthorize("hasAuthority('sync:read')")
    @Operation(summary = "Synchronisation job with its step log")
    public SyncJobDetailResponse get(@PathVariable UUID id) {
        return syncService.get(currentUserProvider.require(), id);
    }
}
