package com.dashboard.platform.audit.service.impl;

import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.dto.request.AuditLogSearchRequest;
import com.dashboard.platform.audit.dto.response.AuditLogResponse;
import com.dashboard.platform.audit.entity.AuditLog;
import com.dashboard.platform.audit.mapper.AuditDetailsCodec;
import com.dashboard.platform.audit.mapper.AuditLogMapper;
import com.dashboard.platform.audit.repository.AuditLogRepository;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.common.util.ClientInfo;
import com.dashboard.platform.common.web.RequestIdFilter;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogServiceImpl implements AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final AuditLogMapper auditLogMapper;
    private final AuditDetailsCodec detailsCodec;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AuditEventRequest event) {
        try {
            ClientInfo client = currentClient();
            auditLogRepository.save(AuditLog.builder()
                    .occurredAt(clock.instant())
                    .actorType(event.actorType())
                    .actorUserId(event.actorUserId())
                    .action(event.action())
                    .targetType(event.targetType())
                    .targetId(event.targetId())
                    .outcome(event.outcome())
                    .requestId(MDC.get(RequestIdFilter.MDC_KEY))
                    .ipAddress(client.ipAddress())
                    .userAgent(client.userAgent())
                    .details(detailsCodec.toJson(event.details()))
                    .build());
        } catch (RuntimeException e) {
            log.error("Failed to record audit event {}", event.action(), e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditLogResponse> search(AuditLogSearchRequest request, Pageable pageable) {
        Pageable unsorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        return PageResponse.from(auditLogRepository.search(blankToNull(request.action()),
                blankToNull(request.targetType()), blankToNull(request.targetId()),
                request.since() == null ? Instant.EPOCH : request.since(), unsorted),
                auditLogMapper::toResponse);
    }

    @Override
    @Transactional
    public int purgeOlderThan(Instant cutoff) {
        return auditLogRepository.deleteOlderThan(cutoff);
    }

    private static ClientInfo currentClient() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return ClientInfo.from(attributes.getRequest());
        }
        return new ClientInfo(null, null);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
