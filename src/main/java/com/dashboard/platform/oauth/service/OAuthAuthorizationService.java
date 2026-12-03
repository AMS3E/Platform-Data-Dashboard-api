package com.dashboard.platform.oauth.service;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.oauth.dto.request.OAuthCallbackRequest;
import com.dashboard.platform.oauth.dto.response.ProvidedTokenResponse;
import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** External platform authorization (System 2). Completely separate from application sign-in. */
public interface OAuthAuthorizationService {

    String BINDING_COOKIE = "pdd_oauth_binding";
    String BINDING_COOKIE_PATH = "/api/integrations";

    ConnectStart startConnect(PlatformCode platform, UUID userId);

    ConnectStart startReconnect(UUID connectionId, UUID userId);

    /**
     * Validates the state and browser binding, exchanges the code and stores the connection.
     * Never throws: returns the frontend URL to redirect to (success page or an {@code oauthError} code).
     */
    URI completeCallback(PlatformCode platform, OAuthCallbackRequest callback, String bindingCookie);

    /**
     * Where to send a callback that arrived on another host than PUBLIC_BASE_URL. A platform's configured redirect URI
     * may point at an https tunnel (TikTok accepts only https, the local dashboard runs on http://localhost), while
     * the browser-binding cookie belongs to PUBLIC_BASE_URL. Returns PUBLIC_BASE_URL + the same path and query when the
     * request host is the configured redirect URI's host and differs from PUBLIC_BASE_URL's host; empty when the
     * callback is processed where it arrived. The target is always PUBLIC_BASE_URL, never taken from the request.
     */
    Optional<URI> callbackRelay(PlatformCode platform, String requestHost, String path, String rawQuery);

    /**
     * Connects with a token the owner created on the platform's own site (Facebook: a Business system user token):
     * checked with the platform, then stored like a sign-in. Throws an API error with the reason when it cannot be used.
     */
    ProvidedTokenResponse connectWithProvidedToken(PlatformCode platform, UUID userId, String accessToken);

    int purgeExpiredStates(Instant cutoff);
}
