package com.dashboard.platform.platform.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.ConnectionAuthorizationLostEvent;
import com.dashboard.platform.common.event.ConnectionDisconnectedEvent;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PurgeRule;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.dto.request.ConnectionSearchRequest;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.mapper.PlatformConnectionMapper;
import com.dashboard.platform.platform.repository.PlatformConnectionRepository;
import com.dashboard.platform.platform.service.ConnectionUpsertResult;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PlatformConnectionServiceImpl implements PlatformConnectionService {

    private final PlatformConnectionRepository connectionRepository;
    private final PlatformConnectionMapper connectionMapper;
    private final TokenManagementService tokenManagementService;
    private final PlatformIntegrationRegistry registry;
    private final AuditLogService auditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ConnectionResponse> list(UUID ownerUserId, ConnectionSearchRequest request, Pageable pageable) {
        Set<PlatformCode> platforms = request.platform() == null || request.platform().isEmpty()
                ? EnumSet.allOf(PlatformCode.class) : request.platform();
        Set<ConnectionStatus> statuses = request.status() == null || request.status().isEmpty()
                ? EnumSet.complementOf(EnumSet.of(ConnectionStatus.DISCONNECTED)) : request.status();
        Pageable page = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100),
                Sort.by(Sort.Direction.DESC, "connectedAt"));
        Page<PlatformConnection> result = connectionRepository.search(ownerUserId, platforms, statuses, page);
        List<UUID> ids = result.getContent().stream().map(PlatformConnection::getId).toList();
        Map<UUID, AccountSummary> summaries = accountSummaries(ids);
        Map<UUID, Instant> expiries = tokenManagementService.authorizationExpiry(ids);
        return PageResponse.from(result, c -> toResponse(c, summaries.getOrDefault(c.getId(), AccountSummary.NONE),
                expiries.get(c.getId())));
    }

    @Override
    @Transactional(readOnly = true)
    public ConnectionResponse get(UUID ownerUserId, UUID connectionId) {
        PlatformConnection connection = requireOwned(ownerUserId, connectionId);
        return toResponse(connection,
                accountSummaries(List.of(connectionId)).getOrDefault(connectionId, AccountSummary.NONE),
                tokenManagementService.authorizationExpiry(List.of(connectionId)).get(connectionId));
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformConnection requireOwned(UUID ownerUserId, UUID connectionId) {
        return connectionRepository.findByIdAndOwnerUserId(connectionId, ownerUserId)
                .orElseThrow(() -> new NotFoundException("Connection not found."));
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformConnection requireById(UUID connectionId) {
        return connectionRepository.findById(connectionId)
                .orElseThrow(() -> new NotFoundException("Connection not found."));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlatformConnection> listOwned(UUID ownerUserId, PlatformCode platform) {
        return connectionRepository.findByOwnerUserIdAndPlatformOrderByConnectedAtAsc(ownerUserId, platform);
    }

    @Override
    @Transactional
    public ConnectionUpsertResult upsertAuthorized(PlatformCode platform, UUID ownerUserId, TokenSet tokens,
            Set<String> requiredScopes) {
        Instant now = clock.instant();
        Set<String> missing = new TreeSet<>(requiredScopes);
        missing.removeAll(tokens.grantedScopes());
        ConnectionStatus status = missing.isEmpty() ? ConnectionStatus.ACTIVE : ConnectionStatus.INSUFFICIENT_SCOPE;
        String reason = missing.isEmpty() ? null : "Some required permissions were not granted.";

        PlatformConnection existing = connectionRepository
                .findFirstByPlatformAndOwnerUserIdAndExternalUserIdAndStatusNot(platform, ownerUserId,
                        tokens.externalUserId(), ConnectionStatus.DISCONNECTED)
                .orElse(null);
        boolean reconnected = existing != null;
        PlatformConnection connection = reconnected ? existing : PlatformConnection.builder()
                .platform(platform).ownerUserId(ownerUserId).externalUserId(tokens.externalUserId())
                .connectedAt(now).build();
        connection.setExternalUserName(tokens.externalUserName());
        connection.setGrantedScopes(new ArrayList<>(new TreeSet<>(tokens.grantedScopes())));
        connection.setStatus(status);
        connection.setStatusReason(reason);
        connection.setLastValidatedAt(now);
        connection.setDisconnectedAt(null);
        connectionRepository.save(connection);
        return new ConnectionUpsertResult(connection.getId(), reconnected, status, missing);
    }

    @Override
    @Transactional
    public void disconnect(UUID ownerUserId, UUID connectionId) {
        PlatformConnection connection = requireOwned(ownerUserId, connectionId);
        if (connection.getStatus() == ConnectionStatus.DISCONNECTED) {
            return;
        }
        doDisconnect(connection, false);
        auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.CONNECTION_DISCONNECTED,
                "CONNECTION", connectionId, AuditOutcome.SUCCESS, Map.of("platform", connection.getPlatform().name())));
    }

    @Override
    @Transactional
    public int disconnectByPlatformIdentity(PlatformCode platform, String externalUserId, boolean purgeData) {
        List<PlatformConnection> connections = connectionRepository.findByPlatformAndExternalUserId(platform, externalUserId);
        int affected = 0;
        for (PlatformConnection connection : connections) {
            if (connection.getStatus() != ConnectionStatus.DISCONNECTED) {
                doDisconnect(connection, true, purgeData);
                auditLogService.record(new AuditEventRequest(com.dashboard.platform.audit.entity.ActorType.PLATFORM_CALLBACK,
                        null, AuditActions.CONNECTION_REVOKED_BY_PLATFORM, "CONNECTION", connection.getId().toString(),
                        AuditOutcome.SUCCESS, Map.of("platform", platform.name(), "purgeData", purgeData)));
                affected++;
            } else if (purgeData) {
                // Already disconnected earlier (history kept): a deletion request still removes the stored data.
                eventPublisher.publishEvent(new ConnectionDisconnectedEvent(connection.getId(),
                        connection.getOwnerUserId(), connection.getPlatform(), true));
                affected++;
            }
        }
        return affected;
    }

    @Override
    @Transactional
    public int markRevokedByPlatform(PlatformCode platform, String externalUserId, String reason) {
        int affected = 0;
        for (PlatformConnection connection : connectionRepository.findByPlatformAndExternalUserId(platform, externalUserId)) {
            if (connection.getStatus() == ConnectionStatus.DISCONNECTED || connection.getStatus() == ConnectionStatus.REVOKED) {
                continue;
            }
            // The listeners mark the connection REVOKED and its accounts NEEDS_REAUTH after this transaction.
            eventPublisher.publishEvent(new ConnectionAuthorizationLostEvent(connection.getId(), true, false, reason));
            auditLogService.record(new AuditEventRequest(com.dashboard.platform.audit.entity.ActorType.PLATFORM_CALLBACK,
                    null, AuditActions.CONNECTION_REVOKED_BY_PLATFORM, "CONNECTION", connection.getId().toString(),
                    AuditOutcome.SUCCESS, Map.of("platform", platform.name(), "purgeData", false)));
            affected++;
        }
        return affected;
    }

    private void doDisconnect(PlatformConnection connection, boolean alreadyRevokedByPlatform) {
        doDisconnect(connection, alreadyRevokedByPlatform, false);
    }

    private void doDisconnect(PlatformConnection connection, boolean alreadyRevokedByPlatform, boolean forcePurge) {
        // Deletes every credential of the connection (user and Page tokens); revocation is best effort.
        tokenManagementService.revokeAndDelete(connection.getId(), connection.getPlatform());
        connection.setStatus(ConnectionStatus.DISCONNECTED);
        connection.setStatusReason(alreadyRevokedByPlatform ? "Access was removed on the platform." : null);
        connection.setDisconnectedAt(clock.instant());
        connectionRepository.save(connection);
        boolean purge = forcePurge
                || registry.dataPolicy(connection.getPlatform()).onDisconnect() == PurgeRule.DELETE_AUTHORIZED_DATA;
        eventPublisher.publishEvent(new ConnectionDisconnectedEvent(connection.getId(), connection.getOwnerUserId(),
                connection.getPlatform(), purge));
    }

    @Override
    @Transactional
    public void markValidated(UUID connectionId) {
        connectionRepository.findById(connectionId).ifPresent(connection -> {
            connection.setLastValidatedAt(clock.instant());
            if (connection.getStatus() == ConnectionStatus.EXPIRED || connection.getStatus() == ConnectionStatus.ERROR) {
                connection.setStatus(ConnectionStatus.ACTIVE);
                connection.setStatusReason(null);
            }
            connectionRepository.save(connection);
        });
    }

    /** Reacts to credential rejections reported by the sync engine. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAuthorizationLost(ConnectionAuthorizationLostEvent event) {
        connectionRepository.findById(event.connectionId()).ifPresent(connection -> {
            if (connection.getStatus() == ConnectionStatus.DISCONNECTED) {
                return;
            }
            connection.setStatus(event.permissionIssue() ? ConnectionStatus.INSUFFICIENT_SCOPE
                    : event.revoked() ? ConnectionStatus.REVOKED : ConnectionStatus.EXPIRED);
            connection.setStatusReason(truncate(event.reason()));
            connectionRepository.save(connection);
        });
    }

    private ConnectionResponse toResponse(PlatformConnection connection, AccountSummary accounts,
            Instant authorizationExpiresAt) {
        Set<String> missing = new TreeSet<>();
        if (registry.isImplemented(connection.getPlatform())) {
            missing.addAll(registry.oauthClient(connection.getPlatform()).requiredScopes());
            missing.removeAll(connection.getGrantedScopes());
        }
        return connectionMapper.toResponse(connection, missing, accounts.count(), accounts.lastSuccessfulSyncAt(),
                authorizationExpiresAt);
    }

    private Map<UUID, AccountSummary> accountSummaries(List<UUID> ids) {
        Map<UUID, AccountSummary> summaries = new HashMap<>();
        if (!ids.isEmpty()) {
            connectionRepository.summarizeAccountsByConnection(ids).forEach(row -> summaries.put((UUID) row[0],
                    new AccountSummary(((Number) row[1]).longValue(), (Instant) row[2])));
        }
        return summaries;
    }

    private record AccountSummary(long count, Instant lastSuccessfulSyncAt) {
        static final AccountSummary NONE = new AccountSummary(0, null);
    }

    private static String truncate(String value) {
        return value == null ? null : value.length() > 500 ? value.substring(0, 500) : value;
    }

    static Set<String> split(String scopes) {
        return scopes == null ? Set.of() : new TreeSet<>(Arrays.asList(scopes.trim().split("[\\s,]+")));
    }
}
