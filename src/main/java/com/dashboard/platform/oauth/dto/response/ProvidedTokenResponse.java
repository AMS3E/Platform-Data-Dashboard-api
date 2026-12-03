package com.dashboard.platform.oauth.dto.response;

import java.util.UUID;

/**
 * The connection made from a provided token. {@code reconnected} is true when the same platform identity (the same
 * system user) was connected before and its token was replaced.
 */
public record ProvidedTokenResponse(UUID connectionId, String externalUserName, boolean reconnected, String status) {
}
