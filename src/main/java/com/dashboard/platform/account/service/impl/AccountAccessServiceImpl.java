package com.dashboard.platform.account.service.impl;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.repository.PlatformAccountRepository;
import com.dashboard.platform.account.service.AccountAccessService;
import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.ConnectionAuthorizedEvent;
import com.dashboard.platform.common.event.ConnectionDisconnectedEvent;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import com.dashboard.platform.integration.spi.PlatformAccountDiscoverer;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.synchronization.service.PlatformSyncService;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class AccountAccessServiceImpl implements AccountAccessService {

    /** Statuses that a working sign-in clears: the account only waited for access. */
    private static final Set<AccountStatus> WAITING_FOR_ACCESS =
            EnumSet.of(AccountStatus.NEEDS_REAUTH, AccountStatus.PERMISSION_MISSING);
    private static final int MAX_REASON_LENGTH = 500;

    private final PlatformConnectionService connectionService;
    private final PlatformAccountRepository accountRepository;
    private final TokenManagementService tokenManagementService;
    private final PlatformIntegrationRegistry registry;
    private final PlatformSyncService syncService;
    private final AuditLogService auditLogService;
    /** Listeners run after the publisher's commit, so their work needs a transaction of its own. */
    private final TransactionTemplate requiresNew;

    public AccountAccessServiceImpl(PlatformConnectionService connectionService,
            PlatformAccountRepository accountRepository, TokenManagementService tokenManagementService,
            PlatformIntegrationRegistry registry, PlatformSyncService syncService, AuditLogService auditLogService,
            PlatformTransactionManager transactionManager) {
        this.connectionService = connectionService;
        this.accountRepository = accountRepository;
        this.tokenManagementService = tokenManagementService;
        this.registry = registry;
        this.syncService = syncService;
        this.auditLogService = auditLogService;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---- listeners: a failure here never changes the outcome of the sign-in or disconnect -----------------------

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConnectionAuthorized(ConnectionAuthorizedEvent event) {
        if (!issuesAccountCredentials(event.platform())) {
            return;
        }
        try {
            AccessUpdate update = renewAfterAuthorization(event.connectionId());
            log.info("{} sign-in {}: {} account credential(s) renewed, {} account(s) restored or moved here, {} lost",
                    event.platform(), event.connectionId(), update.renewed(), update.relinked(), update.lost());
        } catch (RuntimeException e) {
            log.warn("Renewing account access after the {} sign-in failed: {}", event.platform(),
                    e.getClass().getSimpleName());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConnectionDisconnected(ConnectionDisconnectedEvent event) {
        // A data-deletion request removes the data too; its accounts are not moved to another sign-in.
        if (event.purgeAuthorizedData() || !issuesAccountCredentials(event.platform())) {
            return;
        }
        try {
            AccessUpdate update = moveFromDisconnected(event.connectionId(), event.ownerUserId());
            if (update.relinked() > 0) {
                log.info("{} connection {} disconnected: {} account(s) moved to another sign-in", event.platform(),
                        event.connectionId(), update.relinked());
            }
        } catch (RuntimeException e) {
            log.warn("Moving the accounts of the disconnected {} connection failed: {}", event.platform(),
                    e.getClass().getSimpleName());
        }
    }

    // ---- service ------------------------------------------------------------------------------------------------

    @Override
    public AccessUpdate renewAfterAuthorization(UUID connectionId) {
        return Objects.requireNonNull(requiresNew.execute(tx -> {
            PlatformConnection connection = connectionService.requireById(connectionId);
            if (!issuesAccountCredentials(connection.getPlatform()) || !connection.isUsable()) {
                return AccessUpdate.NONE;
            }
            UUID owner = connection.getOwnerUserId();
            List<PlatformConnection> owned = connectionService.listOwned(owner, connection.getPlatform());
            List<PlatformAccount> accounts = authorizedAccounts(
                    accountRepository.findByOwnerUserIdAndPlatformAndRemovedAtIsNull(owner, connection.getPlatform()), owner);
            List<PlatformAccount> linked = accounts.stream()
                    .filter(a -> connectionId.equals(a.getConnectionId())).toList();
            // Waiting for access on another sign-in of the owner, because that sign-in no longer works (disconnected,
            // expired, revoked) or no longer shares the account (a person's Facebook sign-in that unticked a Page):
            // brought here when this sign-in can read it, for example a Page a Business system user can read.
            List<PlatformAccount> stranded = accounts.stream()
                    .filter(a -> !connectionId.equals(a.getConnectionId()) && WAITING_FOR_ACCESS.contains(a.getStatus()))
                    .toList();
            if (linked.isEmpty() && stranded.isEmpty()) {
                return AccessUpdate.NONE;
            }
            Listings listings = new Listings(registry.discoverer(connection.getPlatform()), externalIds(accounts));
            if (!listings.of(connection).available()) {
                // The platform could not be asked: nothing is changed, the next sign-in or selection retries.
                return AccessUpdate.NONE;
            }
            List<PlatformConnection> others = owned.stream()
                    .filter(c -> !c.getId().equals(connectionId) && c.getStatus() == ConnectionStatus.ACTIVE)
                    .toList();
            List<PlatformConnection> thisFirst = Stream.concat(Stream.of(connection), others.stream()).toList();

            int renewed = 0;
            int relinked = 0;
            int lost = 0;
            for (PlatformAccount account : linked) {
                switch (link(account, thisFirst, listings, "sign-in")) {
                    case RENEWED -> renewed++;
                    case RELINKED -> relinked++;
                    case NONE -> {
                        markAccessLost(account, connection, listings);
                        lost++;
                    }
                }
            }
            for (PlatformAccount account : stranded) {
                if (link(account, List.of(connection), listings, "sign-in") == LinkResult.RELINKED) {
                    relinked++;
                }
            }
            return new AccessUpdate(renewed, relinked, lost);
        }));
    }

    @Override
    public AccessUpdate moveFromDisconnected(UUID connectionId, UUID ownerUserId) {
        return Objects.requireNonNull(requiresNew.execute(tx -> {
            PlatformConnection disconnected = connectionService.requireById(connectionId);
            if (!issuesAccountCredentials(disconnected.getPlatform())
                    || !disconnected.getOwnerUserId().equals(ownerUserId)) {
                return AccessUpdate.NONE;
            }
            List<PlatformAccount> accounts = authorizedAccounts(
                    accountRepository.findByConnectionIdAndRemovedAtIsNull(connectionId), ownerUserId);
            List<PlatformConnection> candidates = connectionService.listOwned(ownerUserId, disconnected.getPlatform())
                    .stream()
                    .filter(c -> !c.getId().equals(connectionId) && c.getStatus() == ConnectionStatus.ACTIVE)
                    .toList();
            if (accounts.isEmpty() || candidates.isEmpty()) {
                return AccessUpdate.NONE;
            }
            Listings listings = new Listings(registry.discoverer(disconnected.getPlatform()), externalIds(accounts));
            int relinked = 0;
            for (PlatformAccount account : accounts) {
                if (link(account, candidates, listings, "disconnect") == LinkResult.RELINKED) {
                    relinked++;
                }
            }
            return new AccessUpdate(0, relinked, 0);
        }));
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private enum LinkResult { RENEWED, RELINKED, NONE }

    /**
     * The added accounts' platform ids, checked by id when a sign-in's list does not name them (Facebook: the "all
     * current and future Pages" choice names no Page, and business-portfolio Pages are missing from /me/accounts).
     */
    private static Set<String> externalIds(List<PlatformAccount> accounts) {
        return accounts.stream().map(PlatformAccount::getExternalAccountId).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Links the account to the first candidate connection that lists it as eligible, with a fresh account credential.
     * RENEWED: same connection, already active (only the credential changed). RELINKED: moved or restored; a sync is
     * queued to fill what was missed.
     */
    private LinkResult link(PlatformAccount account, List<PlatformConnection> candidates, Listings listings,
            String trigger) {
        for (PlatformConnection candidate : candidates) {
            Listing listing = listings.of(candidate);
            DiscoveredAccount found = listing.find(account.getExternalAccountId());
            if (found == null || !found.eligible()) {
                continue;
            }
            Optional<TokenSet> credential;
            try {
                credential = listings.discoverer().accountCredentials(listing.tokens(), account.getExternalAccountId());
            } catch (PlatformApiException e) {
                log.warn("No account credential from connection {} for account {}: {}", candidate.getId(),
                        account.getId(), e.getClass().getSimpleName());
                continue;
            }
            UUID previous = account.getConnectionId();
            boolean moved = !candidate.getId().equals(previous);
            boolean restored = account.getStatus() != AccountStatus.ACTIVE;
            if (moved) {
                // The old credential belonged to the previous sign-in.
                tokenManagementService.deleteAccountCredentials(account.getId());
            }
            account.setConnectionId(candidate.getId());
            account.setStatus(AccountStatus.ACTIVE);
            account.setStatusReason(null);
            account.setDisplayName(found.displayName());
            if (found.avatarUrl() != null) {
                account.setAvatarUrl(found.avatarUrl());
            }
            account.setAvailablePermissions(new ArrayList<>(found.availablePermissions()));
            accountRepository.saveAndFlush(account);
            credential.ifPresent(token -> tokenManagementService.storeAccountToken(candidate.getId(), account.getId(), token));
            if (!moved && !restored) {
                return LinkResult.RENEWED;
            }
            syncService.queueInitialSync(account.getOwnerUserId(), account.getId(), account.getPlatform());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("platform", account.getPlatform().name());
            details.put("trigger", trigger);
            details.put("fromConnection", previous == null ? "none" : previous.toString());
            details.put("toConnection", candidate.getId().toString());
            details.put("restored", restored);
            auditLogService.record(AuditEventRequest.bySystem(AuditActions.ACCOUNT_RELINKED, "ACCOUNT", account.getId(),
                    AuditOutcome.SUCCESS, details));
            return LinkResult.RELINKED;
        }
        return LinkResult.NONE;
    }

    /** The sign-in no longer lists the account (or lost the task it needs) and no other sign-in of the owner does. */
    private void markAccessLost(PlatformAccount account, PlatformConnection connection, Listings listings) {
        if (account.getStatus() == AccountStatus.PAUSED) {
            return;
        }
        String platform = connection.getPlatform().displayName();
        String noun = account.getAccountType() == AccountType.FACEBOOK_PAGE ? "Page" : "account";
        String who = connection.getExternalUserName() == null ? "this " + platform + " account"
                : connection.getExternalUserName();
        DiscoveredAccount found = listings.of(connection).find(account.getExternalAccountId());
        // Facebook keeps one list of shared Pages per profile; a sign-in that leaves a Page unticked removes it.
        // A Business system user (connected with its token) has no login screen: its Pages are assigned in Business
        // Settings, so the reason says where to assign the Page again.
        boolean systemUser = who.endsWith("(system user)");
        String reason = found != null && found.ineligibleReason() != null
                ? found.ineligibleReason()
                : account.getAccountType() == AccountType.FACEBOOK_PAGE && systemUser
                        ? "This Page is no longer assigned to " + who + ". In Business Settings > Users > System users, "
                                + "choose Assign assets and add the Page again with access to its insights."
                : account.getAccountType() == AccountType.FACEBOOK_PAGE
                        ? platform + " no longer shares this Page with " + who + ": the last sign-in on Facebook's "
                                + "screen did not include it. Facebook keeps one list of shared Pages for each profile, so "
                                + "reconnect and tick this Page together with the other Pages you use, or add it through "
                                + "another Facebook account that manages it."
                        : platform + " no longer shares this " + noun + " with " + who + ". Reconnect and select the "
                                + noun + " on " + platform + "'s screen, or add it through another " + platform
                                + " account that manages it.";
        account.setStatus(AccountStatus.PERMISSION_MISSING);
        account.setStatusReason(reason.length() > MAX_REASON_LENGTH ? reason.substring(0, MAX_REASON_LENGTH) : reason);
        accountRepository.saveAndFlush(account);
        auditLogService.record(AuditEventRequest.bySystem(AuditActions.ACCOUNT_ACCESS_LOST, "ACCOUNT", account.getId(),
                AuditOutcome.SUCCESS, Map.of("platform", account.getPlatform().name(),
                        "connection", connection.getId().toString(), "listed", found != null)));
    }

    private boolean issuesAccountCredentials(PlatformCode platform) {
        return registry.isImplemented(platform) && registry.discoverer(platform).issuesAccountCredentials();
    }

    private static List<PlatformAccount> authorizedAccounts(List<PlatformAccount> accounts, UUID owner) {
        return accounts.stream()
                .filter(a -> owner.equals(a.getOwnerUserId()) && a.getAccessMode() == AccessMode.AUTHORIZED
                        && a.getStatus() != AccountStatus.PAUSED && a.getStatus() != AccountStatus.REMOVED)
                .toList();
    }

    /** One live listing per connection and run (the platform is asked at most once per sign-in). */
    private record Listing(TokenSet tokens, Map<String, DiscoveredAccount> accounts) {

        static final Listing UNAVAILABLE = new Listing(null, Map.of());

        boolean available() {
            return tokens != null;
        }

        DiscoveredAccount find(String externalAccountId) {
            return accounts.get(externalAccountId);
        }
    }

    private final class Listings {

        private final PlatformAccountDiscoverer discoverer;
        private final Set<String> candidateIds;
        private final Map<UUID, Listing> cache = new HashMap<>();

        Listings(PlatformAccountDiscoverer discoverer, Set<String> candidateIds) {
            this.discoverer = discoverer;
            this.candidateIds = candidateIds;
        }

        PlatformAccountDiscoverer discoverer() {
            return discoverer;
        }

        Listing of(PlatformConnection connection) {
            return cache.computeIfAbsent(connection.getId(), id -> list(connection));
        }

        private Listing list(PlatformConnection connection) {
            try {
                TokenSet tokens = tokenManagementService.connectionTokens(connection.getId(), connection.getPlatform())
                        .withIdentity(connection.getExternalUserId(), connection.getExternalUserName());
                Map<String, DiscoveredAccount> accounts = discoverer.discover(tokens, candidateIds).stream()
                        .collect(Collectors.toMap(DiscoveredAccount::externalAccountId, Function.identity(),
                                (a, b) -> a, LinkedHashMap::new));
                return new Listing(tokens, accounts);
            } catch (PlatformApiException e) {
                log.warn("Listing the accounts of connection {} failed: {}", connection.getId(),
                        e.getClass().getSimpleName());
                return Listing.UNAVAILABLE;
            }
        }
    }
}
