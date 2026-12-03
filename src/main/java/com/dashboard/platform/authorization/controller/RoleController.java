package com.dashboard.platform.authorization.controller;

import com.dashboard.platform.authorization.dto.response.RoleResponse;
import com.dashboard.platform.authorization.service.RoleService;
import com.dashboard.platform.common.response.ItemsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/roles")
@RequiredArgsConstructor
@Tag(name = "Administration")
public class RoleController {

    private final RoleService roleService;

    @GetMapping
    @PreAuthorize("hasAuthority('user:manage')")
    @Operation(summary = "List roles and their permissions")
    public ItemsResponse<RoleResponse> listRoles() {
        return new ItemsResponse<>(roleService.listRoles());
    }
}
