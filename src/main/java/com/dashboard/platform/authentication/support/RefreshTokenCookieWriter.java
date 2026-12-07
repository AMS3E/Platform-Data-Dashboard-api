package com.dashboard.platform.authentication.support;

import com.dashboard.platform.authentication.service.IssuedRefreshToken;
import com.dashboard.platform.security.JwtProperties;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Builds the refresh-token cookie: HttpOnly (unreadable by JavaScript), Secure, SameSite=Strict and scoped to
 * {@code /api/auth}, so it is only sent to the refresh and logout endpoints. Without "Remember me" it has no
 * Max-Age, so the browser drops it when the session ends.
 */
@Component
@RequiredArgsConstructor
public class RefreshTokenCookieWriter {

    public static final String PATH = "/api/auth";

    private final JwtProperties properties;
    private final Clock clock;

    public ResponseCookie create(IssuedRefreshToken token) {
        ResponseCookie.ResponseCookieBuilder cookie = base(token.value());
        if (token.persistent()) {
            Duration maxAge = Duration.between(clock.instant(), token.expiresAt());
            cookie.maxAge(maxAge.isNegative() ? Duration.ZERO : maxAge);
        }
        return cookie.build();
    }

    public ResponseCookie clear() {
        return base("").maxAge(Duration.ZERO).build();
    }

    public String cookieName() {
        return properties.refreshCookieName();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(properties.refreshCookieName(), value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Strict")
                .path(PATH);
    }
}
