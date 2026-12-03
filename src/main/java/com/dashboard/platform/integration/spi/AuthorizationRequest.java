package com.dashboard.platform.integration.spi;

import java.net.URI;
import java.util.Set;

/**
 * Parameters for building a platform consent URL.
 *
 * @param codeChallenge S256 PKCE challenge (as encoded by {@link PlatformOAuthClient#codeChallenge}), or null when the
 *     platform flow does not use PKCE
 */
public record AuthorizationRequest(URI redirectUri, String state, String codeChallenge, Set<String> scopes,
        boolean forceConsent) {
}
