package com.dashboard.platform.analytics.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.analytics.repository.MetricWriteRepository;
import com.dashboard.platform.analytics.service.DataRetentionService;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.AccountRemovedEvent;
import com.dashboard.platform.common.event.ConnectionAuthorizationLostEvent;
import com.dashboard.platform.common.event.ConnectionDisconnectedEvent;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PurgeRule;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Enforces platform data rules:
 * <ul>
 *   <li>YouTube public statistics are deleted after 30 days (Developer Policies III.E.4.b).</li>
 *   <li>Authorized YouTube data is deleted when the owner disconnects or revokes access (III.D.2.3).</li>
 *   <li>Data is deleted on request when an account is removed with purgeData=true.</li>
 *   <li>Content items the platform stopped returning (deleted videos) are deleted 30 days later (III.E.4.b).</li>
 *   <li>Per-content daily values older than a platform's content history retention are thinned to each item's
 *       newest value (TikTok: 90 days).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DataRetentionServiceImpl implements DataRetentionService {

    private final MetricWriteRepository writeRepository;
    private final PlatformIntegrationRegistry registry;
    private final PlatformAccountService accountService;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Override
    @Transactional
    public int purgeExpiredPublicData() {
        int total = 0;
        for (PlatformCode platform : PlatformCode.values()) {
            Optional<Duration> retention = registry.dataPolicy(platform).publicDataRetention();
            if (retention.isPresent()) {
                int deleted = writeRepository.deletePublicDataCollectedBefore(platform.id(),
                        clock.instant().minus(retention.get()));
                if (deleted > 0) {
                    auditLogService.record(AuditEventRequest.bySystem(AuditActions.DATA_PURGED, "PLATFORM",
                            platform.name(), AuditOutcome.SUCCESS,
                            Map.of("reason", "public-data-retention", "rows", deleted)));
                }
                total += deleted;
            }
        }
        return total;
    }

    /** Live-counter samples serve the "today, yesterday, last 7 days" hourly charts; older ones are not kept. */
    static final Duration SAMPLE_RETENTION = Duration.ofDays(8);

    @Override
    @Transactional
    public int purgeOldSamples() {
        return writeRepository.deleteSamplesBefore(clock.instant().minus(SAMPLE_RETENTION));
    }

    /**
     * A video YouTube stops returning is hidden at once and deleted after this period, so a video that returns (a
     * private video made visible again, a passing API problem) keeps its history.
     */
    static final Duration REMOVED_CONTENT_RETENTION = Duration.ofDays(30);

    @Override
    @Transactional
    public int purgeRemovedContent() {
        int deleted = writeRepository.deleteContentRemovedBefore(clock.instant().minus(REMOVED_CONTENT_RETENTION));
        if (deleted > 0) {
            auditLogService.record(AuditEventRequest.bySystem(AuditActions.DATA_PURGED, "CONTENT", "removed",
                    AuditOutcome.SUCCESS, Map.of("reason", "removed-content-retention", "items", deleted)));
        }
        return deleted;
    }

    @Override
    @Transactional
    public int purgeOldContentHistory() {
        int total = 0;
        for (PlatformCode platform : PlatformCode.values()) {
            Optional<Duration> retention = registry.dataPolicy(platform).contentHistoryRetention();
            if (retention.isEmpty()) {
                continue;
            }
            java.time.LocalDate before = java.time.LocalDate.ofInstant(clock.instant(), java.time.ZoneOffset.UTC)
                    .minusDays(retention.get().toDays());
            int deleted = writeRepository.deleteContentHistoryBefore(platform.id(), before);
            if (deleted > 0) {
                auditLogService.record(AuditEventRequest.bySystem(AuditActions.DATA_PURGED, "PLATFORM", platform.name(),
                        AuditOutcome.SUCCESS, Map.of("reason", "content-history-retention", "rows", deleted,
                                "before", before.toString())));
            }
            total += deleted;
        }
        return total;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAccountRemoved(AccountRemovedEvent event) {
        if (event.purgeData()) {
            int deleted = writeRepository.deleteAccountData(event.accountId(), null);
            audit(event.accountId().toString(), "account-removed", deleted);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onConnectionDisconnected(ConnectionDisconnectedEvent event) {
        if (event.purgeAuthorizedData()) {
            purgeAuthorizedData(accountService.listByConnectionIncludingRemoved(event.connectionId()),
                    "connection-disconnected");
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAuthorizationLost(ConnectionAuthorizationLostEvent event) {
        if (!event.revoked()) {
            return;
        }
        List<PlatformAccount> accounts = accountService.listByConnection(event.connectionId());
        if (!accounts.isEmpty()
                && registry.dataPolicy(accounts.getFirst().getPlatform()).onDisconnect() == PurgeRule.DELETE_AUTHORIZED_DATA) {
            purgeAuthorizedData(accounts, "authorization-revoked");
        }
    }

    private void purgeAuthorizedData(List<PlatformAccount> accounts, String reason) {
        for (PlatformAccount account : accounts) {
            int deleted = writeRepository.deleteAccountData(account.getId(), AccessMode.AUTHORIZED);
            audit(account.getId().toString(), reason, deleted);
        }
    }

    private void audit(String accountId, String reason, int rows) {
        log.info("Purged {} rows for account {} ({})", rows, accountId, reason);
        auditLogService.record(AuditEventRequest.bySystem(AuditActions.DATA_PURGED, "ACCOUNT", accountId,
                AuditOutcome.SUCCESS, Map.of("reason", reason, "rows", rows)));
    }
}
