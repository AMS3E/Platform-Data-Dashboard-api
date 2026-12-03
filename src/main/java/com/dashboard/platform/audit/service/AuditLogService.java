package com.dashboard.platform.audit.service;

import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.dto.request.AuditLogSearchRequest;
import com.dashboard.platform.audit.dto.response.AuditLogResponse;
import com.dashboard.platform.common.response.PageResponse;
import java.time.Instant;
import org.springframework.data.domain.Pageable;

public interface AuditLogService {

    /**
     * Records an audit entry in its own transaction, so failures are kept even when the caller rolls back.
     * Never throws: an audit write failure is logged and must not break the business operation.
     */
    void record(AuditEventRequest event);

    PageResponse<AuditLogResponse> search(AuditLogSearchRequest request, Pageable pageable);

    int purgeOlderThan(Instant cutoff);
}
