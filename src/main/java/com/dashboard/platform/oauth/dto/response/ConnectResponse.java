package com.dashboard.platform.oauth.dto.response;

import java.net.URI;
import java.time.Instant;

/** Platform consent URL to which the frontend navigates the browser. */
public record ConnectResponse(URI authorizationUrl, Instant expiresAt) {
}
