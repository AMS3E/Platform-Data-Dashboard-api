package com.dashboard.platform.audit.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.audit.dto.request.AuditLogSearchRequest;
import com.dashboard.platform.audit.dto.response.AuditLogResponse;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/audit-logs")
@RequiredArgsConstructor
@Tag(name = "Administration")
public class AuditLogController {

    private final AuditLogService auditLogService;

    @GetMapping
    @PreAuthorize("hasAuthority('audit:read')")
    @Operation(summary = "Search the security audit trail (newest first)")
    public PageResponse<AuditLogResponse> search(@Valid @ParameterObject @ModelAttribute AuditLogSearchRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return auditLogService.search(request, pageable);
    }
}
