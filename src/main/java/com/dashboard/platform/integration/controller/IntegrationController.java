package com.dashboard.platform.integration.controller;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.response.ItemsResponse;
import com.dashboard.platform.oauth.dto.request.OAuthCallbackRequest;
import com.dashboard.platform.oauth.dto.request.ProvidedTokenRequest;
import com.dashboard.platform.oauth.dto.response.ConnectResponse;
import com.dashboard.platform.oauth.dto.response.ProvidedTokenResponse;
import com.dashboard.platform.oauth.service.ConnectStart;
import com.dashboard.platform.oauth.service.OAuthAuthorizationService;
import com.dashboard.platform.platform.dto.response.IntegrationResponse;
import com.dashboard.platform.platform.service.PlatformCatalogService;
import com.dashboard.platform.security.CurrentUserProvider;
import com.dashboard.platform.security.JwtProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * External platform integrations (System 2: platform OAuth). The connect endpoint returns the official consent URL;
 * the platform later redirects the browser to the callback, which is validated with the state and binding cookie.
 */
@RestController
@RequestMapping("/api/integrations")
@RequiredArgsConstructor
@Tag(name = "Integrations")
public class IntegrationController {

    private final PlatformCatalogService catalogService;
    private final OAuthAuthorizationService oauthAuthorizationService;
    private final CurrentUserProvider currentUserProvider;
    private final JwtProperties jwtProperties;

    @GetMapping
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Supported platforms with the caller's connection and account summary")
    public ItemsResponse<IntegrationResponse> list() {
        return new ItemsResponse<>(catalogService.listIntegrations(currentUserProvider.requireUserId()));
    }

    @GetMapping("/{platform}/connect")
    @PreAuthorize("hasAuthority('integration:manage')")
    @Operation(summary = "Start platform authorization; returns the official consent URL and sets a binding cookie")
    public ResponseEntity<ConnectResponse> connect(@PathVariable PlatformCode platform) {
        ConnectStart start = oauthAuthorizationService.startConnect(platform, currentUserProvider.requireUserId());
        ResponseCookie cookie = ResponseCookie.from(OAuthAuthorizationService.BINDING_COOKIE, start.bindingValue())
                .httpOnly(true).secure(jwtProperties.cookieSecure()).sameSite("Lax")
                .path(OAuthAuthorizationService.BINDING_COOKIE_PATH).maxAge(Duration.ofMinutes(10)).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(start.response());
    }

    @PostMapping("/{platform}/token")
    @PreAuthorize("hasAuthority('integration:manage')")
    @Operation(summary = "Connect with a token created on the platform's own site (Facebook: a Business system user "
            + "token); the token is checked with the platform, stored encrypted and never returned")
    public ResponseEntity<ProvidedTokenResponse> connectWithToken(@PathVariable PlatformCode platform,
            @Valid @RequestBody ProvidedTokenRequest request) {
        ProvidedTokenResponse response = oauthAuthorizationService.connectWithProvidedToken(platform,
                currentUserProvider.requireUserId(), request.accessToken());
        return ResponseEntity.status(response.reconnected() ? HttpStatus.OK : HttpStatus.CREATED).body(response);
    }

    @GetMapping({"/{platform}/callback", "/{platform}/callback/"})
    @SecurityRequirements
    @Operation(summary = "Platform OAuth redirect target; validates state and binding, then redirects to the UI")
    public ResponseEntity<Void> callback(@PathVariable PlatformCode platform,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String code,
            @RequestParam(name = "auth_code", required = false) String authCode,
            @RequestParam(required = false) String scope,
            @RequestParam(name = "scopes", required = false) String scopes,
            @RequestParam(required = false) String error,
            @RequestParam(name = "error_description", required = false) String errorDescription,
            @RequestParam(name = "error_reason", required = false) String errorReason,
            @CookieValue(name = OAuthAuthorizationService.BINDING_COOKIE, required = false) String binding,
            HttpServletRequest request) {
        // A callback that arrived on an https tunnel (TikTok on a local dashboard) is sent on to PUBLIC_BASE_URL,
        // where the browser-binding cookie lives, and validated there.
        Optional<URI> relay = oauthAuthorizationService.callbackRelay(platform,
                ServletUriComponentsBuilder.fromCurrentRequest().build().getHost(), request.getRequestURI(),
                rawQuery(request));
        if (relay.isPresent()) {
            return ResponseEntity.status(HttpStatus.SEE_OTHER).location(relay.get())
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .header("Referrer-Policy", "no-referrer").build();
        }
        // TikTok reports the granted scopes as "scopes", Google and Meta as "scope".
        String granted = scope != null && !scope.isBlank() ? scope : scopes;
        URI target = oauthAuthorizationService.completeCallback(platform,
                new OAuthCallbackRequest(state, code, authCode, granted, error, errorDescription, errorReason), binding);
        ResponseCookie clear = ResponseCookie.from(OAuthAuthorizationService.BINDING_COOKIE, "")
                .httpOnly(true).secure(jwtProperties.cookieSecure()).sameSite("Lax")
                .path(OAuthAuthorizationService.BINDING_COOKIE_PATH).maxAge(Duration.ZERO).build();
        return ResponseEntity.status(HttpStatus.FOUND).location(target)
                .header(HttpHeaders.SET_COOKIE, clear.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    /** The query string as received, or rebuilt (encoded) from the parameters when the container does not keep it. */
    private static String rawQuery(HttpServletRequest request) {
        if (request.getQueryString() != null) {
            return request.getQueryString();
        }
        java.util.StringJoiner query = new java.util.StringJoiner("&");
        request.getParameterMap().forEach((name, values) -> {
            for (String value : values) {
                query.add(java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8) + "="
                        + java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8));
            }
        });
        return query.length() == 0 ? null : query.toString();
    }
}
