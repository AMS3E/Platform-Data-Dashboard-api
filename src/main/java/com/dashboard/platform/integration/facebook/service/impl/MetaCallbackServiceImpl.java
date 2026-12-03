package com.dashboard.platform.integration.facebook.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.ActorType;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.util.SecureTokens;
import com.dashboard.platform.config.AppProperties;
import com.dashboard.platform.integration.facebook.dto.response.DataDeletionCallbackResponse;
import com.dashboard.platform.integration.facebook.dto.response.DataDeletionStatusResponse;
import com.dashboard.platform.integration.facebook.service.FacebookIntegrationService;
import com.dashboard.platform.integration.facebook.service.MetaCallbackService;
import com.dashboard.platform.oauth.entity.DataDeletionRequest;
import com.dashboard.platform.oauth.entity.DeletionStatus;
import com.dashboard.platform.oauth.repository.DataDeletionRequestRepository;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

@Slf4j
@Service
@RequiredArgsConstructor
public class MetaCallbackServiceImpl implements MetaCallbackService {

    private final FacebookIntegrationService facebook;
    private final PlatformConnectionService connectionService;
    private final DataDeletionRequestRepository deletionRepository;
    private final AuditLogService auditLogService;
    private final AppProperties appProperties;
    private final Clock clock;

    @Override
    @Transactional
    public void deauthorize(String signedRequest) {
        String userId = verify(signedRequest);
        int affected = connectionService.disconnectByPlatformIdentity(PlatformCode.FACEBOOK, userId, false);
        log.info("Meta deauthorize callback processed ({} connections)", affected);
    }

    @Override
    @Transactional
    public DataDeletionCallbackResponse requestDeletion(String signedRequest) {
        String userId = verify(signedRequest);
        String code = SecureTokens.randomUrlSafe(18);
        DataDeletionRequest request = DataDeletionRequest.builder()
                .platform(PlatformCode.FACEBOOK)
                .externalUserId(userId)
                .confirmationCode(code)
                .status(DeletionStatus.RECEIVED)
                .requestedAt(clock.instant())
                .build();
        deletionRepository.save(request);
        int affected = connectionService.disconnectByPlatformIdentity(PlatformCode.FACEBOOK, userId, true);
        // Credentials are deleted in this transaction; metric data is purged right after commit by the
        // disconnect listeners (DataRetentionService), so the request is complete once this commits.
        request.setStatus(DeletionStatus.COMPLETED);
        request.setCompletedAt(clock.instant());
        deletionRepository.save(request);
        auditLogService.record(new AuditEventRequest(ActorType.PLATFORM_CALLBACK, null,
                AuditActions.DATA_DELETION_REQUESTED, "DATA_DELETION_REQUEST", request.getId().toString(),
                AuditOutcome.SUCCESS, Map.of("platform", PlatformCode.FACEBOOK.name(), "connections", affected)));
        String url = UriComponentsBuilder.fromUri(appProperties.publicBaseUrl())
                .replacePath("/api/public/data-deletion/{code}").buildAndExpand(code).toUriString();
        return new DataDeletionCallbackResponse(url, code);
    }

    @Override
    @Transactional(readOnly = true)
    public DataDeletionStatusResponse deletionStatus(String confirmationCode) {
        return deletionRepository.findByConfirmationCode(confirmationCode)
                .map(r -> new DataDeletionStatusResponse(r.getConfirmationCode(), r.getStatus().name(),
                        r.getRequestedAt(), r.getCompletedAt()))
                .orElseThrow(() -> new NotFoundException("Deletion request not found."));
    }

    private String verify(String signedRequest) {
        return facebook.verifySignedRequest(signedRequest).orElseThrow(() -> {
            auditLogService.record(new AuditEventRequest(ActorType.PLATFORM_CALLBACK, null,
                    AuditActions.OAUTH_CALLBACK_REJECTED, "PLATFORM", PlatformCode.FACEBOOK.name(), AuditOutcome.DENIED,
                    Map.of("reason", "invalid signed_request")));
            return new BadRequestException("invalid-signed-request", "The signed_request is missing or invalid.");
        });
    }
}
