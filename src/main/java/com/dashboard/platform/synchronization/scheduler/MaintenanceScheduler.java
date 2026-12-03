package com.dashboard.platform.synchronization.scheduler;

import com.dashboard.platform.analytics.service.DataRetentionService;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authentication.service.RefreshTokenService;
import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.oauth.service.OAuthAuthorizationService;
import com.dashboard.platform.synchronization.repository.SyncLogRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Housekeeping: data-retention purges (platform policies), expired OAuth states, refresh tokens and old logs. */
@Slf4j
@Component
@RequiredArgsConstructor
public class MaintenanceScheduler {

    private final DataRetentionService dataRetentionService;
    private final OAuthAuthorizationService oauthAuthorizationService;
    private final RefreshTokenService refreshTokenService;
    private final AuditLogService auditLogService;
    private final SyncLogRepository syncLogRepository;
    private final SyncProperties properties;
    private final Clock clock;

    /** Hourly: platform retention rules must be applied promptly (YouTube public data ≤ 30 days). */
    @Scheduled(cron = "0 7 * * * *", zone = "UTC")
    public void hourly() {
        int purged = dataRetentionService.purgeExpiredPublicData() + dataRetentionService.purgeOldSamples()
                + dataRetentionService.purgeRemovedContent();
        int states = oauthAuthorizationService.purgeExpiredStates(clock.instant());
        if (purged > 0 || states > 0) {
            log.info("Maintenance: purged {} public data rows and {} expired OAuth states", purged, states);
        }
    }

    @Scheduled(cron = "0 23 3 * * *", zone = "UTC")
    @Transactional
    public void daily() {
        Instant now = clock.instant();
        int tokens = refreshTokenService.purgeExpired(now.minus(Duration.ofDays(30)));
        int logs = syncLogRepository.deleteOlderThan(now.minus(properties.syncLogRetention()));
        int audits = auditLogService.purgeOlderThan(now.minus(properties.auditRetention()));
        int contentHistory = dataRetentionService.purgeOldContentHistory();
        log.info("Maintenance: deleted {} expired refresh tokens, {} sync logs, {} audit entries, {} old per-content "
                + "values", tokens, logs, audits, contentHistory);
    }
}
