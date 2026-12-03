package com.dashboard.platform.dashboard.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.entity.AuditLog;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.repository.AuditLogRepository;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.dashboard.dto.response.ActivityItemResponse;
import com.dashboard.platform.dashboard.service.ActivityService;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.repository.PlatformConnectionRepository;
import com.dashboard.platform.synchronization.entity.SyncJob;
import com.dashboard.platform.synchronization.entity.SyncJobType;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import com.dashboard.platform.synchronization.repository.SyncJobRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ActivityServiceImpl implements ActivityService {

    /** Actions the user performed themselves. */
    private static final Set<String> USER_ACTIONS = Set.of(AuditActions.CONNECTION_CREATED,
            AuditActions.CONNECTION_RECONNECTED, AuditActions.CONNECTION_FAILED, AuditActions.CONNECTION_DISCONNECTED,
            AuditActions.ACCOUNT_ADDED, AuditActions.PUBLIC_ACCOUNT_ADDED, AuditActions.ACCOUNT_REMOVED,
            AuditActions.PASSWORD_CHANGED);
    /** Events performed by the system or a platform on the user's connections and accounts. */
    private static final Set<String> TARGET_ACTIONS = Set.of(AuditActions.CONNECTION_REVOKED_BY_PLATFORM,
            AuditActions.TOKEN_REFRESHED, AuditActions.DATA_PURGED, AuditActions.USER_ROLES_CHANGED);
    private static final int MAX_LIMIT = 100;

    private final AuditLogRepository auditLogRepository;
    private final SyncJobRepository syncJobRepository;
    private final PlatformAccountRepository accountRepository;
    private final PlatformConnectionRepository connectionRepository;

    @Override
    public List<ActivityItemResponse> recent(UUID ownerUserId, int limit) {
        int size = Math.max(1, Math.min(limit, MAX_LIMIT));
        Map<UUID, PlatformAccount> accounts = accountRepository.findByOwnerUserId(ownerUserId).stream()
                .collect(Collectors.toMap(PlatformAccount::getId, Function.identity()));
        Map<UUID, PlatformConnection> connections = connectionRepository.findByOwnerUserId(ownerUserId).stream()
                .collect(Collectors.toMap(PlatformConnection::getId, Function.identity()));
        List<String> targetIds = new ArrayList<>();
        accounts.keySet().forEach(id -> targetIds.add(id.toString()));
        connections.keySet().forEach(id -> targetIds.add(id.toString()));
        targetIds.add(ownerUserId.toString());

        List<ActivityItemResponse> items = new ArrayList<>();
        auditLogRepository.findActivity(ownerUserId, USER_ACTIONS, targetIds, TARGET_ACTIONS, PageRequest.of(0, size))
                .forEach(entry -> items.add(fromAudit(entry, accounts, connections)));
        // Statistics refreshes run every half hour (videos every two hours); only the ones that failed are worth listing.
        syncJobRepository.findActivity(ownerUserId,
                        java.util.EnumSet.of(SyncJobType.CHANNEL_STATISTICS, SyncJobType.CONTENT_METRICS),
                        java.util.EnumSet.of(SyncStatus.SUCCEEDED, SyncStatus.PARTIAL, SyncStatus.CANCELLED),
                        PageRequest.of(0, size))
                .forEach(job -> items.add(fromSync(job, accounts)));
        items.sort(Comparator.comparing(ActivityItemResponse::occurredAt).reversed());
        return items.size() > size ? List.copyOf(items.subList(0, size)) : items;
    }

    private static ActivityItemResponse fromSync(SyncJob job, Map<UUID, PlatformAccount> accounts) {
        PlatformAccount account = job.getPlatformAccountId() == null ? null : accounts.get(job.getPlatformAccountId());
        String name = account == null ? platformName(job.getPlatform()) : account.getDisplayName();
        String kind = switch (job.getJobType()) {
            case BACKFILL -> "History import";
            case ACCOUNT_METRICS -> "Metrics sync";
            case HISTORY_REFRESH -> "History refresh";
            case CHANNEL_STATISTICS -> "Statistics refresh";
            case CONTENT_METRICS -> "Content statistics refresh";
            case TOKEN_VALIDATION -> "Authorization check";
            case RETENTION_PURGE -> "Data retention clean-up";
        };
        String type;
        String severity;
        String title;
        String detail = null;
        if (job.getStatus() == SyncStatus.SUCCEEDED) {
            type = "SYNC_SUCCEEDED";
            severity = "SUCCESS";
            title = kind + " completed for " + name;
        } else if (job.getStatus() == SyncStatus.PARTIAL) {
            type = "SYNC_PARTIAL";
            severity = "WARNING";
            title = kind + " partly completed for " + name;
            detail = job.getErrorMessage();
        } else if (job.getStatus() == SyncStatus.CANCELLED) {
            type = "SYNC_CANCELLED";
            severity = "INFO";
            title = kind + " cancelled for " + name;
        } else {
            type = "SYNC_FAILED";
            severity = "ERROR";
            title = kind + " failed for " + name;
            detail = job.getErrorMessage();
        }
        return new ActivityItemResponse("sync-" + job.getId(), job.getFinishedAt(), type, severity, title, detail,
                job.getPlatform(), job.getPlatformAccountId(), job.getConnectionId());
    }

    private static ActivityItemResponse fromAudit(AuditLog entry, Map<UUID, PlatformAccount> accounts,
            Map<UUID, PlatformConnection> connections) {
        UUID targetId = parse(entry.getTargetId());
        PlatformAccount account = targetId == null ? null : accounts.get(targetId);
        PlatformConnection connection = targetId == null ? null : connections.get(targetId);
        PlatformCode platform = account != null ? account.getPlatform() : connection != null ? connection.getPlatform() : null;
        String platformName = platformName(platform);
        String accountName = account == null ? "an account" : account.getDisplayName();
        String connectionName = connection == null || connection.getExternalUserName() == null
                ? platformName : platformName + " (" + connection.getExternalUserName() + ")";
        boolean failed = entry.getOutcome() != AuditOutcome.SUCCESS;
        Map<String, String> view = new HashMap<>();
        switch (entry.getAction()) {
            case AuditActions.CONNECTION_CREATED -> put(view, "ACCOUNT_CONNECTED", "SUCCESS", connectionName + " connected");
            case AuditActions.CONNECTION_RECONNECTED -> put(view, "ACCOUNT_RECONNECTED", "SUCCESS", connectionName + " reconnected");
            case AuditActions.CONNECTION_FAILED -> put(view, "CONNECTION_FAILED", "ERROR", "A platform connection failed");
            case AuditActions.CONNECTION_DISCONNECTED -> put(view, "ACCOUNT_DISCONNECTED", "INFO", connectionName + " disconnected");
            case AuditActions.CONNECTION_REVOKED_BY_PLATFORM -> put(view, "CONNECTION_REVOKED", "WARNING",
                    "Access to " + connectionName + " was removed on the platform");
            case AuditActions.ACCOUNT_ADDED, AuditActions.PUBLIC_ACCOUNT_ADDED -> put(view, "ACCOUNT_ADDED", "SUCCESS",
                    accountName + " added" + (platform == null ? "" : " (" + platformName + ")"));
            case AuditActions.ACCOUNT_REMOVED -> put(view, "ACCOUNT_REMOVED", "INFO", accountName + " removed");
            case AuditActions.TOKEN_REFRESHED -> put(view, "TOKEN_REFRESHED", "INFO", "Access token refreshed for " + connectionName);
            case AuditActions.DATA_PURGED -> put(view, "DATA_PURGED", "INFO", "Stored data deleted for " + accountName
                    + " (platform data policy)");
            case AuditActions.USER_ROLES_CHANGED -> put(view, "PERMISSION_CHANGED", "INFO", "Your dashboard roles changed");
            case AuditActions.PASSWORD_CHANGED -> put(view, "PASSWORD_CHANGED", "INFO", "Your password was changed");
            default -> put(view, entry.getAction(), "INFO", entry.getAction());
        }
        String severity = failed && !"ERROR".equals(view.get("severity")) ? "WARNING" : view.get("severity");
        return new ActivityItemResponse("audit-" + entry.getId(), entry.getOccurredAt(), view.get("type"), severity,
                view.get("title"), null, platform, account == null ? null : account.getId(),
                connection == null ? null : connection.getId());
    }

    private static void put(Map<String, String> view, String type, String severity, String title) {
        view.put("type", type);
        view.put("severity", severity);
        view.put("title", title);
    }

    private static String platformName(PlatformCode platform) {
        return platform == null ? "Platform" : platform.displayName();
    }

    private static UUID parse(String value) {
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
