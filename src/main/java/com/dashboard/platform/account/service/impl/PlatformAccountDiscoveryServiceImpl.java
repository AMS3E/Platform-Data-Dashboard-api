package com.dashboard.platform.account.service.impl;

import com.dashboard.platform.account.dto.SelectionOutcome;
import com.dashboard.platform.account.dto.request.AccountSelectionRequest;
import com.dashboard.platform.account.dto.response.AccountSelectionResponse;
import com.dashboard.platform.account.dto.response.AccountSelectionResult;
import com.dashboard.platform.account.dto.response.DiscoveredAccountResponse;
import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.mapper.PlatformAccountMapper;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.account.service.PlatformAccountDiscoveryService;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.event.ConnectionAuthorizationLostEvent;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.UnprocessableException;
import com.dashboard.platform.common.exception.UpstreamException;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.PublicAccountResolver;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PlatformAccountDiscoveryServiceImpl implements PlatformAccountDiscoveryService {

    private final PlatformConnectionService connectionService;
    private final PlatformAccountRepository accountRepository;
    private final PlatformAccountMapper accountMapper;
    private final TokenManagementService tokenManagementService;
    private final PlatformIntegrationRegistry registry;
    private final PlatformSyncService syncService;
    private final AuditLogService auditLogService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    @Transactional
    public List<DiscoveredAccountResponse> discover(UUID ownerUserId, UUID connectionId) {
        PlatformConnection connection = usableConnection(ownerUserId, connectionId);
        Map<String, PlatformAccount> existing = accountRepository
                .findByOwnerUserIdAndPlatformAndRemovedAtIsNull(ownerUserId, connection.getPlatform()).stream()
                .collect(Collectors.toMap(PlatformAccount::getExternalAccountId, Function.identity(), (a, b) -> a));
        // Publicly tracked accounts are offered too when this authorization can read them (managed channels). Where
        // account credentials come from the sign-in (Facebook Pages), every added account is checked as well: Facebook
        // may not list a Page it still shares ("all current and future Pages", business-portfolio Pages).
        boolean recheckAdded = registry.discoverer(connection.getPlatform()).issuesAccountCredentials();
        Set<String> candidates = existing.values().stream()
                .filter(a -> a.getAccessMode() == AccessMode.PUBLIC || recheckAdded)
                .map(PlatformAccount::getExternalAccountId).collect(Collectors.toSet());
        List<DiscoveredAccount> discovered = discoverLive(connection, tokens(connection), candidates);
        // Names stored for this owner's accounts, removed ones included, for accounts the platform cannot describe.
        Map<String, PlatformAccount> everStored = discovered.stream().anyMatch(d -> d.displayName().equals(d.externalAccountId()))
                ? accountRepository.findByOwnerUserId(ownerUserId).stream()
                        .filter(a -> a.getPlatform() == connection.getPlatform() && a.getDisplayName() != null)
                        .collect(Collectors.toMap(PlatformAccount::getExternalAccountId, Function.identity(), (a, b) -> a))
                : Map.of();
        return discovered.stream().map(d -> {
            PlatformAccount account = existing.get(d.externalAccountId());
            boolean added = account != null && connectionId.equals(account.getConnectionId())
                    && account.getAccessMode() == AccessMode.AUTHORIZED;
            return accountMapper.toDiscoveredResponse(
                    withStoredName(d, account != null ? account : everStored.get(d.externalAccountId())), added,
                    account == null ? null : account.getId());
        }).toList();
    }

    /**
     * A platform that cannot read an account's name returns its id instead (Facebook refusing a shared Page): the name
     * stored when the account was added is shown then.
     */
    private static DiscoveredAccount withStoredName(DiscoveredAccount d, PlatformAccount stored) {
        if (stored == null || stored.getDisplayName() == null || !d.displayName().equals(d.externalAccountId())) {
            return d;
        }
        return new DiscoveredAccount(d.externalAccountId(), d.accountType(), stored.getDisplayName().trim(), d.handle(),
                d.avatarUrl() != null ? d.avatarUrl() : stored.getAvatarUrl(), d.externalParentId(),
                d.reportingTimezone(), d.currencyCode(), d.availablePermissions(), d.eligible(), d.ineligibleReason(),
                d.statistics());
    }

    @Override
    @Transactional
    public AccountSelectionResponse select(UUID ownerUserId, UUID connectionId, AccountSelectionRequest request) {
        PlatformConnection connection = usableConnection(ownerUserId, connectionId);
        TokenSet tokens = tokens(connection);
        PlatformAccountDiscoverer discoverer = registry.discoverer(connection.getPlatform());
        Map<String, DiscoveredAccount> discovered = discoverLive(connection, tokens,
                        Set.copyOf(request.externalAccountIds())).stream()
                .collect(Collectors.toMap(DiscoveredAccount::externalAccountId, Function.identity(), (a, b) -> a));

        List<AccountSelectionResult> results = new ArrayList<>();
        for (String externalId : request.externalAccountIds()) {
            DiscoveredAccount account = discovered.get(externalId);
            if (account == null) {
                results.add(new AccountSelectionResult(externalId, SelectionOutcome.NOT_FOUND, null, null,
                        "This account is not accessible with the current authorization."));
                continue;
            }
            if (!account.eligible()) {
                results.add(new AccountSelectionResult(externalId, SelectionOutcome.INELIGIBLE, null, null,
                        account.ineligibleReason()));
                continue;
            }
            Optional<PlatformAccount> existing = accountRepository
                    .findByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNull(ownerUserId,
                            connection.getPlatform(), externalId);
            PlatformAccount saved;
            SelectionOutcome outcome;
            boolean restored = false;
            if (existing.isPresent()) {
                PlatformAccount current = existing.get();
                if (connectionId.equals(current.getConnectionId()) && current.getAccessMode() == AccessMode.AUTHORIZED
                        && current.getStatus() == AccountStatus.ACTIVE) {
                    results.add(new AccountSelectionResult(externalId, SelectionOutcome.ALREADY_ADDED, current.getId(),
                            null, null));
                    continue;
                }
                // Re-link to this connection (reconnect) or upgrade a public-only account to authorized access.
                saved = accountRepository.saveAndFlush(relink(current, connectionId, account));
                outcome = SelectionOutcome.RELINKED;
            } else {
                // An account removed earlier comes back with its kept history instead of starting a new record.
                Optional<PlatformAccount> removed = accountRepository
                        .findFirstByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNotNullOrderByRemovedAtDesc(
                                ownerUserId, connection.getPlatform(), externalId);
                if (removed.isPresent()) {
                    PlatformAccount previous = removed.get();
                    previous.setRemovedAt(null);
                    saved = accountRepository.saveAndFlush(relink(previous, connectionId, account));
                    outcome = SelectionOutcome.RELINKED;
                    restored = true;
                } else {
                    saved = accountRepository.saveAndFlush(PlatformAccountServiceImpl.newAccount(ownerUserId,
                            connection.getPlatform(), connectionId, AccessMode.AUTHORIZED, account));
                    outcome = SelectionOutcome.ADDED;
                }
            }
            discoverer.accountCredentials(tokens, externalId)
                    .ifPresent(pageToken -> tokenManagementService.storeAccountToken(connectionId, saved.getId(), pageToken));
            UUID jobId = syncService.queueInitialSync(ownerUserId, saved.getId(), saved.getPlatform());
            auditLogService.record(AuditEventRequest.byUser(ownerUserId, AuditActions.ACCOUNT_ADDED, "ACCOUNT",
                    saved.getId(), AuditOutcome.SUCCESS, Map.of("platform", saved.getPlatform().name(),
                            "outcome", outcome.name(), "restored", restored)));
            results.add(new AccountSelectionResult(externalId, outcome, saved.getId(), jobId, null));
        }
        return new AccountSelectionResponse(results);
    }

    /** Authorized access through this connection, with the name and permissions the platform reports now. */
    private static PlatformAccount relink(PlatformAccount account, UUID connectionId, DiscoveredAccount discovered) {
        account.setConnectionId(connectionId);
        account.setAccessMode(AccessMode.AUTHORIZED);
        account.setStatus(AccountStatus.ACTIVE);
        account.setStatusReason(null);
        account.setDisplayName(discovered.displayName());
        account.setAvailablePermissions(new ArrayList<>(discovered.availablePermissions()));
        return account;
    }

    @Override
    @Transactional
    public DiscoveredAccountResponse lookup(UUID ownerUserId, UUID connectionId, String channel) {
        PlatformConnection connection = usableConnection(ownerUserId, connectionId);
        PublicAccountResolver resolver = registry.publicResolver(connection.getPlatform())
                .orElseThrow(() -> new BadRequestException("lookup-not-supported",
                        connection.getPlatform().displayName() + " accounts are listed by the platform; choose one above."));
        DiscoveredAccount found;
        try {
            found = resolver.resolve(channel);
        } catch (PlatformNotConfiguredException e) {
            throw new ConflictException("platform-not-configured",
                    "Looking up a channel needs the YouTube API key (YOUTUBE_API_KEY) on the server.");
        } catch (PlatformApiException e) {
            throw new UpstreamException("platform-unavailable", "The channel could not be looked up right now.", e);
        }
        // The live check with this sign-in's token: Google answers only for channels the Google account owns or manages.
        DiscoveredAccount accessible = discoverLive(connection, tokens(connection), Set.of(found.externalAccountId())).stream()
                .filter(d -> d.externalAccountId().equals(found.externalAccountId()))
                .findFirst()
                .orElseThrow(() -> new UnprocessableException("channel-not-accessible", "This Google sign-in cannot read "
                        + "YouTube Analytics for " + found.displayName() + (found.handle() == null ? "" : " (" + found.handle() + ")")
                        + ". Sign in with the Google account that owns the channel, or ask the owner to add this Google "
                        + "account in YouTube Studio → Settings → Permissions."));
        Optional<PlatformAccount> existing = accountRepository.findByOwnerUserIdAndPlatformAndExternalAccountIdAndRemovedAtIsNull(
                ownerUserId, connection.getPlatform(), accessible.externalAccountId());
        boolean added = existing.isPresent() && connectionId.equals(existing.get().getConnectionId())
                && existing.get().getAccessMode() == AccessMode.AUTHORIZED;
        return accountMapper.toDiscoveredResponse(accessible, added, existing.map(PlatformAccount::getId).orElse(null));
    }

    private PlatformConnection usableConnection(UUID ownerUserId, UUID connectionId) {
        PlatformConnection connection = connectionService.requireOwned(ownerUserId, connectionId);
        if (!connection.isUsable()) {
            throw new ConflictException("platform-token-expired",
                    "This connection must be re-authorized before accounts can be discovered.");
        }
        return connection;
    }

    private TokenSet tokens(PlatformConnection connection) {
        try {
            // Stored credentials carry no identity; integrations such as TikTok address the account by it.
            return tokenManagementService.connectionTokens(connection.getId(), connection.getPlatform())
                    .withIdentity(connection.getExternalUserId(), connection.getExternalUserName());
        } catch (TokenInvalidException e) {
            eventPublisher.publishEvent(new ConnectionAuthorizationLostEvent(connection.getId(), e.isRevoked(), false,
                    e.getMessage()));
            throw new ConflictException("platform-token-expired",
                    "The authorization has expired or was revoked. Reconnect to continue.");
        }
    }

    private List<DiscoveredAccount> discoverLive(PlatformConnection connection, TokenSet tokens, Set<String> candidates) {
        try {
            List<DiscoveredAccount> accounts = registry.discoverer(connection.getPlatform()).discover(tokens, candidates);
            connectionService.markValidated(connection.getId());
            return accounts;
        } catch (TokenInvalidException e) {
            eventPublisher.publishEvent(new ConnectionAuthorizationLostEvent(connection.getId(), e.isRevoked(), false,
                    e.getMessage()));
            throw new ConflictException("platform-token-expired",
                    "The authorization has expired or was revoked. Reconnect to continue.");
        } catch (InsufficientPermissionException e) {
            throw new ConflictException("insufficient-platform-permission",
                    "The authorization does not include the permissions needed to list accounts.");
        } catch (PlatformNotConfiguredException e) {
            // E.g. the Google Analytics Admin API is not enabled in the OAuth client's Cloud project: the message says
            // which API to enable, so it is shown as is instead of a generic "try later" that retrying never fixes.
            log.warn("Account discovery for {} connection {} failed: {} ({})", connection.getPlatform(),
                    connection.getId(), e.getMessage(), e.getPlatformErrorCode());
            throw new ConflictException("platform-not-configured", e.getMessage());
        } catch (PlatformApiException e) {
            // Platform exception messages never carry tokens or response bodies (PlatformApiException contract).
            log.warn("Account discovery for {} connection {} failed: {} {} ({})", connection.getPlatform(),
                    connection.getId(), e.getClass().getSimpleName(), e.getMessage(), e.getPlatformErrorCode());
            throw new UpstreamException("platform-unavailable", "Accounts could not be loaded from the platform right now.", e);
        }
    }
}
