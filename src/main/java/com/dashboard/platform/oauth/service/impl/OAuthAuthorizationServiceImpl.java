package com.dashboard.platform.oauth.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.event.ConnectionAuthorizedEvent;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.common.exception.ConflictException;
import com.dashboard.platform.common.exception.ServiceUnavailableException;
import com.dashboard.platform.common.exception.UnprocessableException;
import com.dashboard.platform.common.util.Hashing;
import com.dashboard.platform.common.util.SecureTokens;
import com.dashboard.platform.config.AppProperties;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformOAuthClient;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.integration.support.Pkce;
import com.dashboard.platform.oauth.dto.request.OAuthCallbackRequest;
import com.dashboard.platform.oauth.dto.response.ConnectResponse;
import com.dashboard.platform.oauth.dto.response.ProvidedTokenResponse;
import com.dashboard.platform.oauth.entity.OAuthPurpose;
import com.dashboard.platform.oauth.entity.OAuthState;
import com.dashboard.platform.oauth.repository.OAuthStateRepository;
import com.dashboard.platform.oauth.service.CallbackRelayProbe;
import com.dashboard.platform.oauth.service.ConnectStart;
import com.dashboard.platform.oauth.service.CredentialEncryptionService;
import com.dashboard.platform.oauth.service.OAuthAuthorizationService;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.service.ConnectionUpsertResult;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * External platform authorization. The callback arrives as a browser redirect without the application's access
 * token, so it is authenticated by: the single-use hashed {@code state} (bound to the user and platform), its
 * 10-minute expiry, and the HttpOnly browser-binding cookie set when the flow started.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OAuthAuthorizationServiceImpl implements OAuthAuthorizationService {

    private final OAuthStateRepository stateRepository;
    private final PlatformIntegrationRegistry registry;
    private final CredentialEncryptionService encryption;
    private final PlatformConnectionService connectionService;
    private final TokenManagementService tokenManagementService;
    private final AuditLogService auditLogService;
    private final AppProperties appProperties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final CallbackRelayProbe relayProbe;

    @Value("${pdd.oauth.state-ttl:PT10M}")
    private Duration stateTtl;

    @Override
    @Transactional
    public ConnectStart startConnect(PlatformCode platform, UUID userId) {
        return createState(platform, userId, OAuthPurpose.CONNECT, null);
    }

    @Override
    @Transactional
    public ConnectStart startReconnect(UUID connectionId, UUID userId) {
        PlatformConnection connection = connectionService.requireOwned(userId, connectionId);
        return createState(connection.getPlatform(), userId, OAuthPurpose.RECONNECT, connectionId);
    }

    private ConnectStart createState(PlatformCode platform, UUID userId, OAuthPurpose purpose, UUID connectionId) {
        PlatformOAuthClient client = registry.oauthClient(platform);
        if (!client.isConfigured()) {
            throw new ConflictException("platform-not-configured",
                    platform.displayName() + " is not configured on this server yet (missing client credentials).");
        }
        // The platform would refuse the sign-in on its own page (TikTok: a redirect URI that is not https).
        client.setupIssue().ifPresent(issue -> {
            throw new ConflictException("platform-setup-incomplete", issue);
        });
        verifyRelayReachable(platform, client);
        Instant now = clock.instant();
        String state = SecureTokens.randomUrlSafe(32);
        String binding = SecureTokens.randomUrlSafe(32);
        String stateHash = Hashing.sha256Hex(state);
        String verifier = client.supportsPkce() ? Pkce.newVerifier() : null;
        URI redirectUri = redirectUri(platform, client);

        stateRepository.save(OAuthState.builder()
                .stateHash(stateHash)
                .userId(userId)
                .platform(platform)
                .purpose(purpose)
                .connectionId(connectionId)
                .codeVerifierEnc(verifier == null ? null : encryption.encrypt(verifier, "oauth-state:" + stateHash))
                .bindingHash(Hashing.sha256Hex(binding))
                .requestedScopes(new ArrayList<>(client.requestedScopes()))
                .redirectUri(redirectUri.toString())
                .createdAt(now)
                .expiresAt(now.plus(stateTtl))
                .build());

        URI url = client.authorizationUrl(new AuthorizationRequest(redirectUri, state,
                verifier == null ? null : client.codeChallenge(verifier), client.requestedScopes(),
                purpose == OAuthPurpose.RECONNECT));
        return new ConnectStart(new ConnectResponse(url, now.plus(stateTtl)), binding);
    }

    @Override
    public URI completeCallback(PlatformCode platform, OAuthCallbackRequest callback, String bindingCookie) {
        if (callback.state() == null || callback.state().isBlank()) {
            return reject(platform, null, "oauth-state-invalid", "missing state");
        }
        String stateHash = Hashing.sha256Hex(callback.state());
        if (stateRepository.consume(stateHash, clock.instant()) != 1) {
            return reject(platform, null, "oauth-state-invalid", "unknown, expired or already used state");
        }
        OAuthState state = stateRepository.findById(stateHash).orElse(null);
        if (state == null || state.getPlatform() != platform) {
            return reject(platform, state == null ? null : state.getUserId(), "oauth-state-mismatch", "platform mismatch");
        }
        if (bindingCookie == null || !Hashing.constantTimeEquals(state.getBindingHash(), Hashing.sha256Hex(bindingCookie))) {
            return reject(platform, state.getUserId(), "oauth-state-mismatch", "browser binding mismatch");
        }
        if (callback.error() != null && !callback.error().isBlank()) {
            // Keep the platform's own error code: "access_denied" also covers a Google account that is not a test
            // user of an app in Testing mode, so the UI needs it to explain what to do.
            String platformError = safeErrorCode(callback.error());
            // Facebook adds error_reason (user_denied when the person cancelled); it is kept in the audit log.
            String reason = callback.errorReason() == null || callback.errorReason().isBlank() ? null
                    : safeErrorCode(callback.errorReason());
            log.info("{} authorization returned error {}{}", platform, platformError, reason == null ? "" : " (" + reason + ")");
            String description = safeErrorText(callback.errorDescription());
            if (reason != null) {
                description = description == null ? "reason: " + reason : description + " (reason: " + reason + ")";
            }
            return reject(platform, state.getUserId(),
                    "access_denied".equals(platformError) ? "oauth-consent-denied" : "oauth-platform-error",
                    "platform returned an error", platformError, description);
        }
        String code = callback.authorizationCode();
        if (code == null || code.isBlank()) {
            return reject(platform, state.getUserId(), "oauth-state-invalid", "missing authorization code");
        }

        PlatformOAuthClient client = registry.oauthClient(platform);
        SecretValue verifier = state.getCodeVerifierEnc() == null ? null
                : SecretValue.of(encryption.decrypt(state.getCodeVerifierEnc(), "oauth-state:" + stateHash));
        TokenSet tokens;
        try {
            tokens = client.exchangeCode(new AuthorizationCallback(code, URI.create(state.getRedirectUri()), verifier,
                    callback.scope()));
        } catch (PlatformApiException e) {
            log.warn("Token exchange with {} failed: {}", platform, e.getClass().getSimpleName());
            auditLogService.record(AuditEventRequest.byUser(state.getUserId(), AuditActions.CONNECTION_FAILED,
                    "PLATFORM", platform.name(), AuditOutcome.FAILURE, Map.of("reason", e.errorCode())));
            return errorRedirect(platform, "platform-token-exchange-failed");
        }

        if (state.getPurpose() == OAuthPurpose.RECONNECT && state.getConnectionId() != null) {
            Optional<PlatformConnection> existing = Optional.of(connectionService.requireById(state.getConnectionId()));
            if (!existing.get().getExternalUserId().equals(tokens.externalUserId())) {
                client.revoke(tokens);
                return reject(platform, state.getUserId(), "reconnect-identity-mismatch",
                        "signed in as a different platform account");
            }
        }

        // The connection and its tokens are saved together: a connection is never left without credentials.
        // The token exchange above stays outside the transaction so no database connection waits on the platform.
        ConnectionUpsertResult result;
        try {
            result = transactionTemplate.execute(tx -> {
                ConnectionUpsertResult upserted = connectionService.upsertAuthorized(platform, state.getUserId(),
                        tokens, client.requiredScopes());
                tokenManagementService.storeConnectionTokens(upserted.connectionId(), tokens);
                // After commit, listeners renew account credentials derived from this sign-in (Facebook Pages).
                eventPublisher.publishEvent(new ConnectionAuthorizedEvent(upserted.connectionId(), state.getUserId(),
                        platform, upserted.reconnected()));
                return upserted;
            });
        } catch (RuntimeException e) {
            // Not revoked: for Google the grant is shared with an existing connection of the same account.
            log.error("Saving the {} authorization failed: {}", platform, e.getClass().getSimpleName());
            auditLogService.record(AuditEventRequest.byUser(state.getUserId(), AuditActions.CONNECTION_FAILED,
                    "PLATFORM", platform.name(), AuditOutcome.FAILURE, Map.of("reason", "connection-save-failed")));
            return errorRedirect(platform, "connection-save-failed");
        }
        auditLogService.record(AuditEventRequest.byUser(state.getUserId(),
                result.reconnected() ? AuditActions.CONNECTION_RECONNECTED : AuditActions.CONNECTION_CREATED,
                "CONNECTION", result.connectionId(), AuditOutcome.SUCCESS,
                Map.of("platform", platform.name(), "status", result.status().name())));
        String outcome = result.status() == ConnectionStatus.INSUFFICIENT_SCOPE ? "insufficient-scope" : "connected";
        return UriComponentsBuilder.fromUri(appProperties.publicBaseUrl())
                .path("/platforms/connections/{id}/select")
                .queryParam("result", outcome)
                .buildAndExpand(result.connectionId()).toUri();
    }

    /**
     * A redirect URI on another host than PUBLIC_BASE_URL is a tunnel (TikTok on a local dashboard). When the tunnel
     * no longer reaches this dashboard (stopped, or a quick tunnel that got a new address), the owner would approve
     * on the platform and then land on a browser error page; stop before sending them there.
     */
    private void verifyRelayReachable(PlatformCode platform, PlatformOAuthClient client) {
        Optional<URI> configured = client.configuredRedirectUri();
        URI publicBase = appProperties.publicBaseUrl();
        if (configured.isEmpty() || configured.get().getHost() == null || publicBase.getHost() == null
                || configured.get().getHost().equalsIgnoreCase(publicBase.getHost())) {
            return;
        }
        if (!relayProbe.reachesThisDashboard(configured.get(), publicBase)) {
            throw new ConflictException("platform-callback-unreachable", platform.displayName() + " would send you "
                    + "back to " + configured.get() + " after you approve, but that address does not reach this "
                    + "dashboard: the tunnel is not running or has a new address. An administrator has to start the "
                    + "tunnel, set the redirect URI to its address and register it with " + platform.displayName()
                    + " (docs/platform-setup.md). To add accounts again from an existing sign-in, use Choose accounts "
                    + "on Connected platforms instead.");
        }
    }

    @Override
    public Optional<URI> callbackRelay(PlatformCode platform, String requestHost, String path, String rawQuery) {
        if (requestHost == null || !registry.isImplemented(platform)) {
            return Optional.empty();
        }
        Optional<URI> configured = registry.oauthClient(platform).configuredRedirectUri();
        URI publicBase = appProperties.publicBaseUrl();
        if (configured.isEmpty() || configured.get().getHost() == null || publicBase.getHost() == null) {
            return Optional.empty();
        }
        String redirectHost = configured.get().getHost();
        if (redirectHost.equalsIgnoreCase(publicBase.getHost()) || !redirectHost.equalsIgnoreCase(requestHost)) {
            return Optional.empty();
        }
        String callbackPath = "/api/integrations/" + platform.slug() + "/callback";
        String relayPath = path != null && path.endsWith("/") ? callbackPath + "/" : callbackPath;
        try {
            URI target = UriComponentsBuilder.fromUri(publicBase).replacePath(relayPath).replaceQuery(rawQuery)
                    .fragment(null).build(true).toUri();
            log.info("{} callback arrived on {}; relaying it to {}", platform, redirectHost, publicBase);
            return Optional.of(target);
        } catch (IllegalArgumentException e) {
            log.warn("{} callback on {} has a malformed query string; not relayed", platform, redirectHost);
            return Optional.empty();
        }
    }

    @Override
    public ProvidedTokenResponse connectWithProvidedToken(PlatformCode platform, UUID userId, String accessToken) {
        PlatformOAuthClient client = registry.oauthClient(platform);
        if (!client.acceptsProvidedTokens()) {
            throw new BadRequestException("provided-token-not-supported",
                    platform.displayName() + " cannot be connected with a token.");
        }
        if (!client.isConfigured()) {
            throw new ConflictException("platform-not-configured",
                    platform.displayName() + " is not configured on this server yet (missing client credentials).");
        }
        // Checked with the platform outside any transaction, so no database connection waits on it.
        TokenSet tokens;
        try {
            tokens = client.acceptProvidedToken(SecretValue.of(accessToken.trim()));
        } catch (TokenInvalidException e) {
            providedTokenFailed(userId, platform, e);
            throw new UnprocessableException("provided-token-rejected", platform.displayName()
                    + " says this token is not valid any more (expired or revoked). Generate a new one.");
        } catch (PlatformContractException e) {
            providedTokenFailed(userId, platform, e);
            // Our own message about what to change (wrong app, not a system user, missing permissions).
            throw new UnprocessableException("provided-token-rejected", e.getMessage());
        } catch (PlatformApiException e) {
            providedTokenFailed(userId, platform, e);
            throw new ServiceUnavailableException("platform-unavailable",
                    platform.displayName() + " could not check the token right now. Try again in a minute.", null);
        }
        ConnectionUpsertResult result = transactionTemplate.execute(tx -> {
            ConnectionUpsertResult upserted = connectionService.upsertAuthorized(platform, userId, tokens,
                    client.requiredScopes());
            tokenManagementService.storeConnectionTokens(upserted.connectionId(), tokens);
            // After commit: Pages are renewed, and Pages waiting for access that this token can read move here.
            eventPublisher.publishEvent(new ConnectionAuthorizedEvent(upserted.connectionId(), userId, platform,
                    upserted.reconnected()));
            return upserted;
        });
        auditLogService.record(AuditEventRequest.byUser(userId,
                result.reconnected() ? AuditActions.CONNECTION_RECONNECTED : AuditActions.CONNECTION_CREATED,
                "CONNECTION", result.connectionId(), AuditOutcome.SUCCESS,
                Map.of("platform", platform.name(), "status", result.status().name(), "method", "provided-token")));
        return new ProvidedTokenResponse(result.connectionId(), tokens.externalUserName(), result.reconnected(),
                result.status().name());
    }

    private void providedTokenFailed(UUID userId, PlatformCode platform, PlatformApiException e) {
        log.warn("A provided {} token was refused: {}", platform, e.getClass().getSimpleName());
        auditLogService.record(AuditEventRequest.byUser(userId, AuditActions.CONNECTION_FAILED, "PLATFORM",
                platform.name(), AuditOutcome.FAILURE, Map.of("reason", e.errorCode(), "method", "provided-token")));
    }

    @Override
    @Transactional
    public int purgeExpiredStates(Instant cutoff) {
        return stateRepository.deleteExpiredBefore(cutoff);
    }

    /**
     * The platform's configured redirect URI if it has one, otherwise
     * {@code <public origin>/api/integrations/<slug>/callback} (trailing slash where the platform requires it).
     */
    private URI redirectUri(PlatformCode platform, PlatformOAuthClient client) {
        return client.configuredRedirectUri().orElseGet(() -> {
            String path = "/api/integrations/" + platform.slug() + "/callback" + (client.redirectUriHasTrailingSlash() ? "/" : "");
            return UriComponentsBuilder.fromUri(appProperties.publicBaseUrl()).replacePath(path).build().toUri();
        });
    }

    private URI reject(PlatformCode platform, UUID userId, String code, String reason) {
        return reject(platform, userId, code, reason, null, null);
    }

    private URI reject(PlatformCode platform, UUID userId, String code, String reason, String platformError,
            String platformErrorDescription) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("code", code);
        details.put("reason", reason);
        if (platformError != null) {
            details.put("platformError", platformError);
        }
        if (platformErrorDescription != null) {
            details.put("platformErrorDescription", platformErrorDescription);
        }
        auditLogService.record(new AuditEventRequest(
                userId == null ? com.dashboard.platform.audit.entity.ActorType.SYSTEM
                        : com.dashboard.platform.audit.entity.ActorType.USER,
                userId, AuditActions.OAUTH_CALLBACK_REJECTED, "PLATFORM", platform.name(),
                platformError != null ? AuditOutcome.FAILURE : AuditOutcome.DENIED, details));
        return errorRedirect(platform, code, platformError);
    }

    private URI errorRedirect(PlatformCode platform, String code) {
        return errorRedirect(platform, code, null);
    }

    private URI errorRedirect(PlatformCode platform, String code, String platformError) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUri(appProperties.publicBaseUrl())
                .path("/platforms")
                .queryParam("oauthError", code)
                .queryParam("platform", platform.slug());
        if (platformError != null) {
            builder.queryParam("platformError", platformError);
        }
        return builder.build().toUri();
    }

    /** OAuth error codes are short tokens (RFC 6749 section 4.1.2.1); anything else is not echoed. */
    static String safeErrorCode(String value) {
        String trimmed = value.trim();
        return trimmed.length() <= 64 && trimmed.matches("[A-Za-z0-9_.-]+") ? trimmed : "unrecognized";
    }

    /** Platform-supplied description for the audit log only: printable characters, at most 300. */
    static String safeErrorText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = value.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        return cleaned.length() <= 300 ? cleaned : cleaned.substring(0, 300);
    }
}
