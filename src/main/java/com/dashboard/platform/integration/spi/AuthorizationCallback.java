package com.dashboard.platform.integration.spi;

import java.net.URI;

/** Data needed for the server-side authorization-code exchange. */
public record AuthorizationCallback(String code, URI redirectUri, SecretValue codeVerifier, String grantedScopes) {

    @Override
    public String toString() {
        return "AuthorizationCallback[code=***, redirectUri=" + redirectUri + "]";
    }
}
