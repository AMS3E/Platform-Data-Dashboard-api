package com.dashboard.platform.platform.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.oauth.dto.response.ConnectResponse;
import com.dashboard.platform.oauth.service.ConnectStart;
import com.dashboard.platform.oauth.service.OAuthAuthorizationService;
import com.dashboard.platform.platform.dto.request.ConnectionSearchRequest;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import com.dashboard.platform.security.CurrentUserProvider;
import com.dashboard.platform.security.JwtProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/platform-connections")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('integration:manage')")
@Tag(name = "Connections")
public class PlatformConnectionController {

    private final PlatformConnectionService connectionService;
    private final OAuthAuthorizationService oauthAuthorizationService;
    private final CurrentUserProvider currentUserProvider;
    private final JwtProperties jwtProperties;

    @GetMapping
    @Operation(summary = "List the caller's platform connections")
    public PageResponse<ConnectionResponse> list(@ParameterObject @ModelAttribute ConnectionSearchRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return connectionService.list(currentUserProvider.requireUserId(), request, pageable);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Connection detail: status, granted and missing permissions, account count")
    public ConnectionResponse get(@PathVariable UUID id) {
        return connectionService.get(currentUserProvider.requireUserId(), id);
    }

    @PostMapping("/{id}/reconnect")
    @Operation(summary = "Re-authorize an expired connection or add missing permissions")
    public ResponseEntity<ConnectResponse> reconnect(@PathVariable UUID id) {
        ConnectStart start = oauthAuthorizationService.startReconnect(id, currentUserProvider.requireUserId());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, bindingCookie(start.bindingValue()).toString())
                .body(start.response());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Disconnect: revoke at the platform, delete credentials, apply the platform data policy")
    public void disconnect(@PathVariable UUID id) {
        connectionService.disconnect(currentUserProvider.requireUserId(), id);
    }

    private ResponseCookie bindingCookie(String value) {
        return ResponseCookie.from(OAuthAuthorizationService.BINDING_COOKIE, value)
                .httpOnly(true).secure(jwtProperties.cookieSecure()).sameSite("Lax")
                .path(OAuthAuthorizationService.BINDING_COOKIE_PATH).maxAge(Duration.ofMinutes(10)).build();
    }
}
