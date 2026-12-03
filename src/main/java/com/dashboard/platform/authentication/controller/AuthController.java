package com.dashboard.platform.authentication.controller;

import com.dashboard.platform.authentication.dto.request.ChangePasswordRequest;
import com.dashboard.platform.authentication.dto.request.LoginRequest;
import com.dashboard.platform.authentication.dto.request.RegisterRequest;
import com.dashboard.platform.authentication.dto.response.AuthResponse;
import com.dashboard.platform.authentication.dto.response.CurrentUserResponse;
import com.dashboard.platform.authentication.service.AuthService;
import com.dashboard.platform.authentication.service.AuthSession;
import com.dashboard.platform.authentication.support.RefreshTokenCookieWriter;
import com.dashboard.platform.common.util.ClientInfo;
import com.dashboard.platform.security.CookieRequestGuard;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Application authentication endpoints (Spring Security + JWT; no Keycloak).
 * The access token is returned in the body; the refresh token only ever travels as an HttpOnly cookie.
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookieWriter cookieWriter;
    private final CookieRequestGuard cookieRequestGuard;
    private final CurrentUserProvider currentUserProvider;

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirements
    @Operation(summary = "Register a dashboard account (role USER)")
    public CurrentUserResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    @SecurityRequirements
    @Operation(summary = "Sign in; returns an access token and sets the refresh-token cookie")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        AuthSession session = authService.login(request, ClientInfo.from(http));
        return withCookie(session);
    }

    @PostMapping("/refresh")
    @SecurityRequirements
    @Operation(summary = "Rotate the refresh-token cookie and issue a new access token")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest http) {
        cookieRequestGuard.verify(http);
        AuthSession session = authService.refresh(refreshCookie(http), ClientInfo.from(http));
        return withCookie(session);
    }

    @PostMapping("/logout")
    @SecurityRequirements
    @Operation(summary = "Revoke the current session and clear the refresh-token cookie")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        cookieRequestGuard.verify(http);
        authService.logout(refreshCookie(http));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookieWriter.clear().toString()).build();
    }

    @GetMapping("/me")
    @Operation(summary = "Current user with roles and permissions")
    public CurrentUserResponse me() {
        return authService.currentUser(currentUserProvider.requireUserId());
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Change the password and sign out every other session")
    public void changePassword(@Valid @RequestBody ChangePasswordRequest request, HttpServletRequest http) {
        authService.changePassword(currentUserProvider.requireUserId(), request, refreshCookie(http));
    }

    private ResponseEntity<AuthResponse> withCookie(AuthSession session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieWriter.create(session.refreshToken()).toString())
                .body(session.response());
    }

    private String refreshCookie(HttpServletRequest http) {
        Cookie[] cookies = http.getCookies();
        if (cookies == null) {
            return null;
        }
        return Arrays.stream(cookies).filter(c -> cookieWriter.cookieName().equals(c.getName()))
                .map(Cookie::getValue).findFirst().orElse(null);
    }
}
