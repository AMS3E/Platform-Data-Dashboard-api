package com.dashboard.platform.security.service;

import com.dashboard.platform.security.AuthenticatedUser;

/** Issues short-lived application access tokens (validation is done by Spring's resource server). */
public interface JwtTokenService {

    IssuedAccessToken issueAccessToken(AuthenticatedUser user);
}
