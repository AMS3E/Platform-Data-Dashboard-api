package com.dashboard.platform.integration.support.google;

import com.dashboard.platform.integration.spi.AuthorizationCallback;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.spi.TokenSet;
import com.dashboard.platform.integration.support.PlatformHttpErrors;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Google OAuth 2.0 web-server flow (authorization code + PKCE S256), shared by YouTube and GA4.
 * {@code access_type=offline} and {@code prompt=consent} make Google issue a refresh token on every consent.
 */
@Slf4j
public class GoogleOAuthClient {

    private static final String PLATFORM = "Google";
    private static final Set<String> IDENTITY_SCOPES = Set.of("openid", "email");

    private final GoogleOAuthSettings settings;
    private final RestClient client;
    private final Clock clock;

    public GoogleOAuthClient(GoogleOAuthSettings settings, PlatformRestClientFactory factory, Clock clock) {
        this.settings = settings;
        this.client = factory.create("");
        this.clock = clock;
    }

    public boolean isConfigured() {
        return settings.isConfigured();
    }

    public URI authorizationUrl(AuthorizationRequest request) {
        requireConfigured();
        Set<String> scopes = new LinkedHashSet<>(IDENTITY_SCOPES);
        scopes.addAll(request.scopes());
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(settings.authorizeUrl())
                .queryParam("response_type", "code")
                .queryParam("client_id", settings.clientId())
                .queryParam("redirect_uri", request.redirectUri().toString())
                .queryParam("scope", String.join(" ", scopes))
                .queryParam("state", request.state())
                .queryParam("access_type", "offline")
                .queryParam("include_granted_scopes", "true")
                .queryParam("prompt", "consent select_account");
        if (request.codeChallenge() != null) {
            builder.queryParam("code_challenge", request.codeChallenge())
                    .queryParam("code_challenge_method", "S256");
        }
        return builder.encode().build().toUri();
    }

    public TokenSet exchangeCode(AuthorizationCallback callback) {
        requireConfigured();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", callback.code());
        form.add("redirect_uri", callback.redirectUri().toString());
        form.add("client_id", settings.clientId());
        form.add("client_secret", settings.clientSecret());
        if (callback.codeVerifier() != null) {
            form.add("code_verifier", callback.codeVerifier().reveal());
        }
        GoogleTokenResponse token = postToken(form);
        GoogleUserInfo user = userInfo(token.accessToken());
        return toTokenSet(token, null).withIdentity(user.sub(), user.email() != null ? user.email() : user.name());
    }

    public TokenSet refresh(TokenSet current) {
        requireConfigured();
        if (!current.hasRefreshToken()) {
            throw new TokenInvalidException("No Google refresh token is stored; reconnect required.", false);
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", current.refreshToken().reveal());
        form.add("client_id", settings.clientId());
        form.add("client_secret", settings.clientSecret());
        GoogleTokenResponse token = postToken(form);
        return toTokenSet(token, current).withIdentity(current.externalUserId(), current.externalUserName());
    }

    public void revoke(TokenSet tokens) {
        if (!settings.isConfigured() || tokens == null) {
            return;
        }
        SecretValue token = tokens.hasRefreshToken() ? tokens.refreshToken() : tokens.accessToken();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", token.reveal());
        try {
            client.post().uri(settings.revokeUrl()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("Google token revocation failed: {}", e.getClass().getSimpleName());
        }
    }

    private GoogleTokenResponse postToken(MultiValueMap<String, String> form) {
        try {
            GoogleTokenResponse response = client.post().uri(settings.tokenUrl())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form).retrieve().body(GoogleTokenResponse.class);
            if (response == null || response.accessToken() == null) {
                throw new PlatformContractException("Google token response had no access token.", null, null);
            }
            return response;
        } catch (RestClientResponseException e) {
            String body = e.getResponseBodyAsString();
            if (e.getStatusCode().value() == 400 && body.contains("invalid_grant")) {
                throw new TokenInvalidException("Google rejected the authorization (invalid_grant).", true,
                        "invalid_grant", e);
            }
            throw PlatformHttpErrors.fromStatus(PLATFORM, e.getStatusCode().value(), PlatformHttpErrors.retryAfter(e),
                    null, e);
        } catch (RestClientException e) {
            throw PlatformHttpErrors.map(PLATFORM, e);
        }
    }

    private GoogleUserInfo userInfo(String accessToken) {
        try {
            GoogleUserInfo info = client.get().uri(settings.userinfoUrl())
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve().body(GoogleUserInfo.class);
            if (info == null || info.sub() == null) {
                throw new PlatformContractException("Google userinfo response had no subject.", null, null);
            }
            return info;
        } catch (PlatformApiException e) {
            throw e;
        } catch (RestClientException e) {
            throw PlatformHttpErrors.map(PLATFORM, e);
        }
    }

    private TokenSet toTokenSet(GoogleTokenResponse token, TokenSet previous) {
        Instant now = clock.instant();
        Set<String> scopes = token.scope() == null
                ? (previous != null ? previous.grantedScopes() : Set.of())
                : new LinkedHashSet<>(Arrays.asList(token.scope().trim().split("\\s+")));
        SecretValue refresh = SecretValue.ofNullable(token.refreshToken());
        if (refresh == null && previous != null) {
            refresh = previous.refreshToken();
        }
        Instant refreshExpires = token.refreshTokenExpiresIn() != null
                ? now.plusSeconds(token.refreshTokenExpiresIn())
                : (previous != null ? previous.refreshExpiresAt() : null);
        return new TokenSet(SecretValue.of(token.accessToken()), refresh,
                token.expiresIn() != null ? now.plusSeconds(token.expiresIn()) : null,
                refreshExpires, scopes, null, null);
    }

    private void requireConfigured() {
        if (!settings.isConfigured()) {
            throw new PlatformNotConfiguredException("Google OAuth client credentials are not configured.");
        }
    }
}
