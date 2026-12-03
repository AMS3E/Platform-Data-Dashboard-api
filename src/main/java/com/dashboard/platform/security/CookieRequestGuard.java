package com.dashboard.platform.security;

import com.dashboard.platform.common.exception.ForbiddenException;
import com.dashboard.platform.config.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * CSRF protection for the only cookie-authenticated endpoints ({@code /api/auth/refresh} and
 * {@code /api/auth/logout}). Besides SameSite=Strict on the cookie, the request must carry
 * {@code X-Requested-With: pdd} (forces a CORS pre-flight cross-site) and, if present, an allowed Origin.
 */
@Component
@RequiredArgsConstructor
public class CookieRequestGuard {

    public static final String HEADER = "X-Requested-With";
    public static final String EXPECTED_VALUE = "pdd";

    private final AppProperties appProperties;

    public void verify(HttpServletRequest request) {
        if (!EXPECTED_VALUE.equals(request.getHeader(HEADER))) {
            throw new ForbiddenException("csrf-check-failed", "The request was rejected by CSRF protection.");
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.equals(appProperties.publicOrigin())
                && !appProperties.cors().allowedOrigins().contains(origin)) {
            throw new ForbiddenException("csrf-check-failed", "The request was rejected by CSRF protection.");
        }
    }
}
