package com.dashboard.platform.account.service.impl;

import com.dashboard.platform.account.dto.response.AccountOwnerResponse;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authentication.repository.UserRepository;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import com.dashboard.platform.account.dto.AccountScope;
import com.dashboard.platform.account.dto.request.AccountSearchRequest;
import com.dashboard.platform.account.dto.request.PublicAccountRequest;
import com.dashboard.platform.account.dto.response.AccountDetailResponse;
import com.dashboard.platform.account.dto.response.AccountPlatformCountResponse;
import com.dashboard.platform.account.dto.response.AccountResponse;
import com.dashboard.platform.account.dto.response.AccountSummaryResponse;
import com.dashboard.platform.account.dto.response.DataPolicyResponse;
import com.dashboard.platform.account.dto.response.MetricCapabilityResponse;
import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.mapper.PlatformAccountMapper;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.account.repository.PlatformStatusCount;
import com.dashboard.platform.account.service.AccountPlatformSummary;
import com.dashboard.platform.account.service.AnalyticsOutcome;
import com.dashboard.platform.account.service.MetricAvailabilityService;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.account.service.StatisticsOutcome;
import com.dashboard.platform.account.service.SyncOutcome;
import com.dashboard.platform.integration.spi.AccountProfile;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.authorization.Permissions;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.AccountRemovedEvent;
import com.dashboard.platform.common.event.ConnectionAuthorizationLostEvent;
import com.dashboard.platform.common.event.ConnectionDisconnectedEvent;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.ForbiddenException;
import com.dashboard.platform.common.exception.NotFoundException;
import com.dashboard.platform.common.exception.UpstreamException;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PublicAccountResolver;
import com.dashboard.platform.integration.spi.PurgeRule;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.security.AuthenticatedUser;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformAccountServiceImpl implements PlatformAccountService {

    private static final Set<String> SORTABLE = Set.of("displayName", "createdAt", "lastSuccessfulSyncAt", "status");
    /** Placeholder for "no connection filter": JPQL {@code in} needs a non-empty collection. */
    private static final UUID NO_CONNECTION = new UUID(0, 0);
    private static final Set<AccountStatus> ATTENTION = EnumSet.of(AccountStatus.NEEDS_REAUTH,
            AccountStatus.PERMISSION_MISSING, AccountStatus.SYNC_FAILING);

    private final PlatformAccountRepository accountRepository;
    private final PlatformAccountMapper accountMapper;
    private final UserRepository userRepository;
    private final PlatformConnectionService connectionService;
    private final TokenManagementService tokenManagementService;
    private final PlatformIntegrationRegistry registry;
    private final PlatformSyncService syncService;
    private final MetricAvailabilityService metricAvailabilityService;
    private final AuditLogService auditLogService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AccountResponse> list(AuthenticatedUser user, AccountSearchRequest request, Pageable pageable) {
        boolean allOwners = request.scope() == AccountScope.ALL;
        if (allOwners && !user.hasPermission(Permissions.ACCOUNT_READ_ALL)) {
            throw new ForbiddenException("forbidden", "You do not have permission to view all accounts.");
        }
        Set<PlatformCode> platforms = request.platform() == null || request.platform().isEmpty()
                ? EnumSet.allOf(PlatformCode.class) : request.platform();
        Set<AccountStatus> statuses = request.status() == null || request.status().isEmpty()
                ? EnumSet.complementOf(EnumSet.of(AccountStatus.REMOVED)) : request.status();
        String pattern = request.q() == null || request.q().isBlank() ? null
                : "%" + request.q().trim().toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%";
        boolean anyConnection = request.connectionId() == null || request.connectionId().isEmpty();
        Set<UUID> connectionIds = anyConnection ? Set.of(NO_CONNECTION) : request.connectionId();
        boolean anyId = request.id() == null || request.id().isEmpty();
        Set<UUID> ids = anyId ? Set.of(NO_CONNECTION) : request.id();
        Page<PlatformAccount> page = accountRepository.search(allOwners, user.id(), platforms, statuses, anyConnection,
                connectionIds, anyId, ids, pattern, sanitize(pageable));
        if (!allOwners) {
            return PageResponse.from(page, accountMapper::toResponse);
        }
        Set<UUID> ownerIds = page.getContent().stream().map(PlatformAccount::getOwnerUserId).collect(Collectors.toSet());
        Map<UUID, AccountOwnerResponse> owners = userRepository.findAllById(ownerIds).stream()
                .collect(Collectors.toMap(User::getId, u -> new AccountOwnerResponse(u.getId(), u.getEmail(), u.getDisplayName())));
        return PageResponse.from(page, account -> accountMapper.toResponse(account, owners.get(account.getOwnerUserId())));
    }

    @Override
    @Transactional(readOnly = true)
    public AccountDetailResponse get(UUID ownerUserId, UUID accountId) {
        PlatformAccount account = requireOwned(ownerUserId, accountId);
        ConnectionResponse connection = account.getConnectionId() == null ? null
                : connectionService.get(ownerUserId, account.getConnectionId());
        AccountSyncStatusResponse status = syncService.status(account, connection);
        List<MetricCapabilityResponse> capabilities = List.of();
        if (registry.isImplemented(account.getPlatform())) {
            try {
                capabilities = metricAvailabilityService.availability(account, toContext(account), status);
            } catch (RuntimeException e) {
                log.debug("Capabilities unavailable for account {}: {}", accountId, e.getClass().getSimpleName());
            }
        }
        PlatformDataPolicy policy = registry.dataPolicy(account.getPlatform());
        DataPolicyResponse dataPolicy = new DataPolicyResponse(
                policy.publicDataRetention().map(d -> (int) d.toDays()).orElse(null),
                policy.derivedMetricsAllowed(), (int) policy.maxHistory().toDays());
        return new AccountDetailResponse(accountMapper.toResponse(account), connection, capabilities, dataPolicy, status);
    }

    @Override
    @Transactional
    public AccountResponse addPublic(UUID ownerUserId, PublicAccountRequest request) {
        PublicAccountResolver resolver = registry.publicResolver(request.platform())
                .orElseThrow(() -> new BadRequestException("public-tracking-not-supported",
                        request.platform().displayName() + " does not offer public data without owner authorization."));
        if (!resolver.isConfigured()) {
            throw new ConflictException("platform-not-configured",
                    request.platform().displayName() + " is not configured on this server.");
        }
        DiscoveredAccount discovered;
        try {
            discovered = resolver.resolve(request.handleOrId().trim());
        } catch (PlatformApiException e) {
            throw new UpstreamException("platform-unavailable", "The channel could not be looked up right now.", e);
        }
        if (accountRepository.findByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNull(ownerUserId,
                request.platform(), discovered.externalAccountId()).isPresent()) {
            throw new ConflictException("account-already-added", "This account is already in your dashboard.");
        }
        PlatformAccount account = accountRepository.saveAndFlush(newAccount(ownerUserId, request.platform(), null,
                AccessMode.PUBLIC, discovered));
        syncService.queueInitialSync(ownerUserId, account.getId(), account.getPlatform());
        auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.PUBLIC_ACCOUNT_ADDED, "ACCOUNT",
                account.getId(), AuditOutcome.SUCCESS, Map.of("platform", request.platform().name())));
        return accountMapper.toResponse(account);
    }

    @Override
    @Transactional
    public void remove(UUID ownerUserId, UUID accountId, boolean purgeData) {
        PlatformAccount account = requireOwned(ownerUserId, accountId);
        boolean policyRequiresPurge = account.getAccessMode() == AccessMode.AUTHORIZED
                && registry.dataPolicy(account.getPlatform()).onDisconnect() == PurgeRule.DELETE_AUTHORIZED_DATA;
        account.setRemovedAt(clock.instant());
        account.setStatus(AccountStatus.REMOVED);
        accountRepository.save(account);
        tokenManagementService.deleteAccountCredentials(accountId);
        eventPublisher.publishEvent(new AccountRemovedEvent(accountId, ownerUserId, account.getPlatform(),
                purgeData || policyRequiresPurge));
        auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.ACCOUNT_REMOVED, "ACCOUNT",
                accountId, AuditOutcome.SUCCESS, Map.of("purgeData", purgeData || policyRequiresPurge)));
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformAccount requireOwned(UUID ownerUserId, UUID accountId) {
        return accountRepository.findByIdAndOwnerUserIdAndRemovedAtIsNull(accountId, ownerUserId)
                .orElseThrow(() -> new NotFoundException("Account not found."));
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformAccount requireById(UUID accountId) {
        return accountRepository.findById(accountId).orElseThrow(() -> new NotFoundException("Account not found."));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlatformAccount> listOwned(UUID ownerUserId, Collection<PlatformCode> platforms) {
        Collection<PlatformCode> filter = platforms == null || platforms.isEmpty()
                ? EnumSet.allOf(PlatformCode.class) : platforms;
        return accountRepository.findOwnedActive(ownerUserId, filter);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlatformAccount> listByConnection(UUID connectionId) {
        return accountRepository.findByConnectionIdAndRemovedAtIsNull(connectionId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlatformAccount> listByConnectionIncludingRemoved(UUID connectionId) {
        return accountRepository.findByConnectionId(connectionId);
    }

    @Override
    public AccountContext toContext(PlatformAccount account) {
        Set<String> scopes = new HashSet<>();
        if (account.getConnectionId() != null && account.getAccessMode() == AccessMode.AUTHORIZED) {
            PlatformConnection connection = connectionService.requireById(account.getConnectionId());
            scopes.addAll(connection.getGrantedScopes());
            UUID connectionId = connection.getId();
            return new AccountContext(account.getId(), account.getExternalAccountId(), account.getExternalParentId(),
                    account.getAccountType(), account.getAccessMode(), account.zoneId(), scopes,
                    () -> tokenManagementService.accountTokens(connectionId, account.getId(), account.getPlatform()));
        }
        return new AccountContext(account.getId(), account.getExternalAccountId(), account.getExternalParentId(),
                account.getAccountType(), AccessMode.PUBLIC, account.zoneId(), scopes, null);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void applySyncOutcome(UUID accountId, SyncOutcome outcome) {
        accountRepository.findById(accountId).ifPresent(account -> {
            account.setLastSyncAt(outcome.at());
            if (outcome.success()) {
                account.setLastSuccessfulSyncAt(outcome.at());
                if (account.getStatus() == AccountStatus.SYNC_FAILING) {
                    account.setStatus(AccountStatus.ACTIVE);
                    account.setStatusReason(null);
                }
            }
            if (outcome.newStatus() != null && !account.isRemoved()) {
                account.setStatus(outcome.newStatus());
                account.setStatusReason(outcome.statusReason());
            }
            if (outcome.earliestDataDate() != null && (account.getHistoryAvailableFrom() == null
                    || outcome.earliestDataDate().isBefore(account.getHistoryAvailableFrom()))) {
                account.setHistoryAvailableFrom(outcome.earliestDataDate());
            }
            if (outcome.latestDataDate() != null) {
                account.setDataAvailableThrough(outcome.latestDataDate());
            }
            accountRepository.save(account);
        });
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordContentStatistics(UUID accountId, StatisticsOutcome outcome) {
        accountRepository.findById(accountId).ifPresent(account -> {
            account.setContentStatisticsAttemptedAt(outcome.at());
            if (outcome.success()) {
                account.setContentStatisticsSyncedAt(outcome.at());
                account.setContentStatisticsError(null);
                if (account.getLastSuccessfulSyncAt() == null || outcome.at().isAfter(account.getLastSuccessfulSyncAt())) {
                    account.setLastSuccessfulSyncAt(outcome.at());
                }
            } else {
                account.setContentStatisticsError(truncate(outcome.error(), 500));
            }
            accountRepository.save(account);
        });
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordStatistics(UUID accountId, StatisticsOutcome outcome) {
        accountRepository.findById(accountId).ifPresent(account -> {
            account.setStatisticsAttemptedAt(outcome.at());
            if (outcome.success()) {
                account.setStatisticsSyncedAt(outcome.at());
                account.setStatisticsError(null);
                if (account.getLastSuccessfulSyncAt() == null || outcome.at().isAfter(account.getLastSuccessfulSyncAt())) {
                    account.setLastSuccessfulSyncAt(outcome.at());
                }
                AccountProfile profile = outcome.profile();
                if (profile != null) {
                    if (hasText(profile.displayName())) {
                        account.setDisplayName(profile.displayName().trim());
                    }
                    if (hasText(profile.handle())) {
                        account.setHandle(profile.handle().trim());
                    }
                    if (hasText(profile.avatarUrl())) {
                        account.setAvatarUrl(profile.avatarUrl().trim());
                    }
                    if (profile.description() != null) {
                        account.setDescription(profile.description());
                    }
                    if (hasText(profile.countryCode()) && profile.countryCode().trim().length() == 2) {
                        account.setCountryCode(profile.countryCode().trim().toUpperCase(java.util.Locale.ROOT));
                    }
                    if (profile.createdOn() != null) {
                        account.setPlatformCreatedOn(profile.createdOn());
                    }
                }
            } else {
                account.setStatisticsError(truncate(outcome.error(), 500));
            }
            accountRepository.save(account);
        });
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAnalytics(UUID accountId, AnalyticsOutcome outcome) {
        accountRepository.findById(accountId).ifPresent(account -> {
            if (outcome.success()) {
                account.setAnalyticsSyncedAt(outcome.at());
                account.setAnalyticsError(null);
                if (outcome.latestReported() != null) {
                    account.setLatestReportedDate(outcome.latestReported());
                }
                if (outcome.latestStored() != null) {
                    account.setDataAvailableThrough(outcome.latestStored());
                }
                account.setPendingReportingFrom(outcome.pendingFrom());
                account.setPendingReportingTo(outcome.pendingTo());
            } else {
                account.setAnalyticsError(truncate(outcome.error(), 500));
            }
            accountRepository.save(account);
        });
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AccountPlatformSummary> summarizeByPlatform(UUID ownerUserId) {
        Map<PlatformCode, long[]> counts = new EnumMap<>(PlatformCode.class);
        Map<PlatformCode, Instant> lastSync = new EnumMap<>(PlatformCode.class);
        for (PlatformAccount account : listOwned(ownerUserId, null)) {
            long[] c = counts.computeIfAbsent(account.getPlatform(), p -> new long[2]);
            c[0]++;
            if (ATTENTION.contains(account.getStatus())) {
                c[1]++;
            }
            if (account.getLastSuccessfulSyncAt() != null) {
                lastSync.merge(account.getPlatform(), account.getLastSuccessfulSyncAt(),
                        (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        List<AccountPlatformSummary> result = new ArrayList<>();
        counts.forEach((platform, c) -> result.add(new AccountPlatformSummary(platform, c[0], c[1],
                lastSync.get(platform))));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public AccountSummaryResponse summarize(UUID ownerUserId) {
        Map<PlatformCode, Map<AccountStatus, Long>> perPlatform = new EnumMap<>(PlatformCode.class);
        for (PlatformCode platform : PlatformCode.values()) {
            perPlatform.put(platform, zeroCounts());
        }
        Map<AccountStatus, Long> overall = zeroCounts();
        for (PlatformStatusCount row : accountRepository.countByPlatformAndStatus(ownerUserId)) {
            if (row.status() == AccountStatus.REMOVED) {
                continue; // removed accounts carry removed_at and are filtered already; kept out defensively
            }
            perPlatform.get(row.platform()).merge(row.status(), row.total(), Long::sum);
            overall.merge(row.status(), row.total(), Long::sum);
        }
        List<AccountPlatformCountResponse> platforms = perPlatform.entrySet().stream()
                .map(e -> new AccountPlatformCountResponse(e.getKey(), sum(e.getValue()), e.getValue()))
                .toList();
        return new AccountSummaryResponse(sum(overall), overall, platforms);
    }

    /** Every status an account can show (all but REMOVED), at zero, in declaration order. */
    private static Map<AccountStatus, Long> zeroCounts() {
        Map<AccountStatus, Long> counts = new EnumMap<>(AccountStatus.class);
        for (AccountStatus status : AccountStatus.values()) {
            if (status != AccountStatus.REMOVED) {
                counts.put(status, 0L);
            }
        }
        return counts;
    }

    private static long sum(Map<AccountStatus, Long> counts) {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onConnectionDisconnected(ConnectionDisconnectedEvent event) {
        accountRepository.updateStatusForConnection(event.connectionId(), AccountStatus.NEEDS_REAUTH,
                "The platform connection was disconnected. Reconnect to resume synchronisation.", clock.instant());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onAuthorizationLost(ConnectionAuthorizationLostEvent event) {
        accountRepository.updateStatusForConnection(event.connectionId(),
                event.permissionIssue() ? AccountStatus.PERMISSION_MISSING : AccountStatus.NEEDS_REAUTH,
                event.reason(), clock.instant());
    }

    static PlatformAccount newAccount(UUID ownerUserId, PlatformCode platform, UUID connectionId, AccessMode mode,
            DiscoveredAccount discovered) {
        return PlatformAccount.builder()
                .ownerUserId(ownerUserId)
                .platform(platform)
                .connectionId(connectionId)
                .externalAccountId(discovered.externalAccountId())
                .externalParentId(discovered.externalParentId())
                .accountType(discovered.accountType())
                .accessMode(mode)
                .displayName(discovered.displayName())
                .handle(discovered.handle())
                .avatarUrl(discovered.avatarUrl())
                .reportingTimezone(discovered.reportingTimezone())
                .currencyCode(discovered.currencyCode())
                .status(AccountStatus.ACTIVE)
                .availablePermissions(new ArrayList<>(discovered.availablePermissions()))
                .build();
    }

    /**
     * Allowed sort fields only. Accounts without a value (never synced) come last in either direction, and name then id
     * break ties so that pages stay stable when many accounts share a value.
     */
    private static Pageable sanitize(Pageable pageable) {
        List<Sort.Order> orders = new ArrayList<>(pageable.getSort().stream()
                .filter(o -> SORTABLE.contains(o.getProperty()))
                .map(Sort.Order::nullsLast)
                .toList());
        if (orders.stream().noneMatch(o -> o.getProperty().equals("displayName"))) {
            orders.add(Sort.Order.asc("displayName"));
        }
        orders.add(Sort.Order.asc("id"));
        return PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100), Sort.by(orders));
    }
}
