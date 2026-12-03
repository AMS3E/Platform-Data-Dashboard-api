package com.dashboard.platform.authentication.service;

import com.dashboard.platform.authentication.dto.response.AuthResponse;

/** Result of login/refresh: the JSON body plus the refresh token the controller sets as a cookie. */
public record AuthSession(AuthResponse response, IssuedRefreshToken refreshToken) {
}
