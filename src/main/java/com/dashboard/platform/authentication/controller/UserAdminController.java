package com.dashboard.platform.authentication.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.authentication.dto.request.UpdateUserRolesRequest;
import com.dashboard.platform.authentication.dto.request.UpdateUserStatusRequest;
import com.dashboard.platform.authentication.dto.request.UserSearchRequest;
import com.dashboard.platform.authentication.dto.response.UserSummaryResponse;
import com.dashboard.platform.authentication.service.UserAdministrationService;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('user:manage')")
@Tag(name = "Administration")
public class UserAdminController {

    private final UserAdministrationService userAdministrationService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping
    @Operation(summary = "Search users")
    public PageResponse<UserSummaryResponse> search(@Valid @ParameterObject @ModelAttribute UserSearchRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return userAdministrationService.search(request, pageable);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a user")
    public UserSummaryResponse get(@PathVariable UUID id) {
        return userAdministrationService.get(id);
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "Enable or disable a user (disabling revokes all sessions)")
    public UserSummaryResponse updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateUserStatusRequest request) {
        return userAdministrationService.updateStatus(id, request, currentUserProvider.requireUserId());
    }

    @PutMapping("/{id}/roles")
    @Operation(summary = "Replace a user's roles")
    public UserSummaryResponse updateRoles(@PathVariable UUID id, @Valid @RequestBody UpdateUserRolesRequest request) {
        return userAdministrationService.updateRoles(id, request, currentUserProvider.requireUserId());
    }
}
