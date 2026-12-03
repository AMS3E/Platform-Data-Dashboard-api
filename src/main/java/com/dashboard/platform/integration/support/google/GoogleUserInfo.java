package com.dashboard.platform.integration.support.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** OpenID Connect userinfo response: {@code sub} identifies the Google account that granted access. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GoogleUserInfo(String sub, String email, String name) {
}
