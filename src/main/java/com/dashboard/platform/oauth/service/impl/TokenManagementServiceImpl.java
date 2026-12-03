package com.dashboard.platform.oauth.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.oauth.entity.CredentialKind;
import com.dashboard.platform.oauth.entity.OAuthCredential;
import com.dashboard.platform.oauth.repository.OAuthCredentialRepository;
import com.dashboard.platform.oauth.service.CredentialEncryptionService;
import com.dashboard.platform.oauth.service.TokenManagementService;
import java.time.Clock;
import java.time.Duration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
public class TokenManagementServiceImpl implements TokenManagementService {

    private static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);

    private final OAuthCredentialRepository credentialRepository;
    private final CredentialEncryptionService encryption;
    private final PlatformIntegrationRegistry registry;
    private final Clock clock;
    private final AuditLogService auditLogService;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;

    @Override
    @Transactional
    public void storeConnectionTokens(UUID connectionId, TokenSet tokens) {
        OAuthCredential credential = credentialRepository
                .findByConnectionIdAndPlatformAccountIdIsNullAndKind(connectionId, CredentialKind.USER)
                .orElseGet(() -> OAuthCredential.builder().connectionId(connectionId).kind(CredentialKind.USER).build());
        write(credential, keepStoredRefreshToken(credential, tokens));
        credentialRepository.save(credential);
    }

    /**
     * A re-authorization may return no refresh token (Google omits it when it considers the grant unchanged).
     * Keep the stored one, re-encrypted with the active key, instead of losing offline access.
     */
    private TokenSet keepStoredRefreshToken(OAuthCredential credential, TokenSet tokens) {
        if (tokens.hasRefreshToken() || credential.getRefreshTokenEnc() == null || credential.getAccessTokenEnc() == null) {
            return tokens;
        }
        TokenSet stored = read(credential);
        return new TokenSet(tokens.accessToken(), stored.refreshToken(), tokens.accessExpiresAt(),
                stored.refreshExpiresAt(), tokens.grantedScopes(), tokens.externalUserId(), tokens.externalUserName());
    }

    @Override
    @Transactional
    public void storeAccountToken(UUID connectionId, UUID accountId, TokenSet tokens) {
        OAuthCredential credential = credentialRepository
                .findByConnectionIdAndPlatformAccountIdAndKind(connectionId, accountId, CredentialKind.PAGE)
                .orElseGet(() -> OAuthCredential.builder().connectionId(connectionId).platformAccountId(accountId)
                        .kind(CredentialKind.PAGE).build());
        write(credential, tokens);
        credentialRepository.save(credential);
    }

    /**
     * Platform failures (missing, expired or revoked authorization; platform unreachable) are reported to the caller
     * without marking the caller's transaction rollback-only: read paths such as the overview catch them and carry on.
     *
     * <p>A refresh runs in its own short read-write transaction, so callers in read-only transactions (page requests
     * such as the overview and audience) can renew an expired access token too.
     */
    @Override
    @Transactional(noRollbackFor = PlatformApiException.class)
    public TokenSet connectionTokens(UUID connectionId, PlatformCode platform) {
        OAuthCredential credential = credentialRepository
                .findByConnectionIdAndPlatformAccountIdIsNullAndKind(connectionId, CredentialKind.USER)
                .orElseThrow(() -> new TokenInvalidException("No stored authorization for this connection.", false));
        TokenSet current = read(credential);
        if (!current.accessExpiresWithin(REFRESH_MARGIN, clock.instant())) {
            return current;
        }
        UUID credentialId = credential.getId();
        TokenSet result;
        try {
            result = refreshTransaction().execute(status -> refreshLocked(credentialId, connectionId, platform));
        } catch (ObjectOptimisticLockingFailureException e) {
            log.debug("Concurrent token refresh for connection {}; using the stored token", connectionId);
            result = null;
        }
        // The caller's copy of the row is now stale; reload it (a plain read, allowed in read-only transactions).
        entityManager.refresh(credential);
        return result != null ? result : read(credential);
    }

    /**
     * One refresh per sign-in at a time: wait for the row lock (held until a concurrent refresh commits), reload, and
     * use the token another job or request may have just refreshed. Runs inside {@link #refreshTransaction()}.
     */
    private TokenSet refreshLocked(UUID credentialId, UUID connectionId, PlatformCode platform) {
        OAuthCredential credential = entityManager.find(OAuthCredential.class, credentialId, LockModeType.PESSIMISTIC_WRITE);
        if (credential == null) {
            throw new TokenInvalidException("No stored authorization for this connection.", false);
        }
        TokenSet current = read(credential);
        if (!current.accessExpiresWithin(REFRESH_MARGIN, clock.instant())) {
            return current;
        }
        Optional<TokenSet> refreshed = registry.oauthClient(platform).refresh(current);
        if (refreshed.isEmpty()) {
            if (current.accessExpiresAt() != null && !current.accessExpiresAt().isAfter(clock.instant())) {
                throw new TokenInvalidException("The authorization has expired and cannot be refreshed.", false);
            }
            return current;
        }
        write(credential, refreshed.get());
        credential.setLastRefreshedAt(clock.instant());
        credentialRepository.saveAndFlush(credential);
        auditLogService.record(AuditEventRequest.bySystem(AuditActions.TOKEN_REFRESHED, "CONNECTION", connectionId,
                AuditOutcome.SUCCESS, Map.of("platform", platform.name())));
        return refreshed.get();
    }

    /** A new read-write transaction, independent of the caller's (which may be read-only). */
    private TransactionTemplate refreshTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    @Override
    @Transactional(noRollbackFor = PlatformApiException.class)
    public TokenSet accountTokens(UUID connectionId, UUID accountId, PlatformCode platform) {
        return credentialRepository.findByConnectionIdAndPlatformAccountIdAndKind(connectionId, accountId, CredentialKind.PAGE)
                .map(this::read)
                .orElseGet(() -> connectionTokens(connectionId, platform));
    }

    @Override
    @Transactional
    public void revokeAndDelete(UUID connectionId, PlatformCode platform) {
        credentialRepository.findByConnectionIdAndPlatformAccountIdIsNullAndKind(connectionId, CredentialKind.USER)
                .ifPresent(credential -> {
                    try {
                        registry.oauthClient(platform).revoke(read(credential));
                    } catch (RuntimeException e) {
                        log.warn("Revocation at {} failed for connection {}: {}", platform, connectionId,
                                e.getClass().getSimpleName());
                    }
                });
        credentialRepository.deleteByConnectionId(connectionId);
    }

    @Override
    @Transactional
    public void deleteAccountCredentials(UUID accountId) {
        credentialRepository.deleteByPlatformAccountId(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Instant> authorizationExpiry(Collection<UUID> connectionIds) {
        Map<UUID, Instant> expiries = new HashMap<>();
        if (connectionIds.isEmpty()) {
            return expiries;
        }
        for (Object[] row : credentialRepository.findRefreshExpiries(connectionIds, CredentialKind.USER)) {
            if (row[1] != null) {
                expiries.put((UUID) row[0], (Instant) row[1]);
            }
        }
        return expiries;
    }

    private void write(OAuthCredential credential, TokenSet tokens) {
        String id = credential.getId().toString();
        credential.setAccessTokenEnc(encryption.encrypt(tokens.accessToken().reveal(), id + ":access"));
        credential.setRefreshTokenEnc(tokens.refreshToken() == null ? null
                : encryption.encrypt(tokens.refreshToken().reveal(), id + ":refresh"));
        credential.setAccessTokenExpiresAt(tokens.accessExpiresAt());
        credential.setRefreshTokenExpiresAt(tokens.refreshExpiresAt());
        credential.setScopes(new ArrayList<>(tokens.grantedScopes()));
        credential.setKeyVersion((short) encryption.activeKeyVersion());
    }

    private TokenSet read(OAuthCredential credential) {
        String id = credential.getId().toString();
        SecretValue access = SecretValue.of(encryption.decrypt(credential.getAccessTokenEnc(), id + ":access"));
        SecretValue refresh = credential.getRefreshTokenEnc() == null ? null
                : SecretValue.of(encryption.decrypt(credential.getRefreshTokenEnc(), id + ":refresh"));
        Instant accessExpires = credential.getAccessTokenExpiresAt();
        return new TokenSet(access, refresh, accessExpires, credential.getRefreshTokenExpiresAt(),
                new HashSet<>(credential.getScopes()), null, null);
    }
}
