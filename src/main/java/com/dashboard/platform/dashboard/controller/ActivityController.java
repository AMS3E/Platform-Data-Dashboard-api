package com.dashboard.platform.dashboard.controller;

import com.dashboard.platform.common.response.ItemsResponse;
import com.dashboard.platform.dashboard.dto.response.ActivityItemResponse;
import com.dashboard.platform.dashboard.service.ActivityService;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/activity")
@RequiredArgsConstructor
@Tag(name = "Activity")
public class ActivityController {

    private final ActivityService activityService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping
    @PreAuthorize("hasAuthority('sync:read')")
    @Operation(summary = "The signed-in user's recent activity (connections, accounts, token refreshes, syncs)")
    public ItemsResponse<ActivityItemResponse> recent(@RequestParam(defaultValue = "30") int limit) {
        return new ItemsResponse<>(activityService.recent(currentUserProvider.requireUserId(), limit));
    }
}
