package com.dashboard.platform.account.controller;

import com.dashboard.platform.account.dto.request.AccountSelectionRequest;
import com.dashboard.platform.account.dto.response.AccountSelectionResponse;
import com.dashboard.platform.account.dto.response.DiscoveredAccountResponse;
import com.dashboard.platform.account.service.PlatformAccountDiscoveryService;
import com.dashboard.platform.common.response.ItemsResponse;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/platform-connections/{connectionId}/accounts")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('integration:manage')")
@Tag(name = "Connections")
public class AccountDiscoveryController {

    private final PlatformAccountDiscoveryService discoveryService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping
    @Operation(summary = "Discover the accounts this connection can access (live call to the platform)")
    public ItemsResponse<DiscoveredAccountResponse> discover(@PathVariable UUID connectionId) {
        return new ItemsResponse<>(discoveryService.discover(currentUserProvider.requireUserId(), connectionId));
    }

    @GetMapping("/lookup")
    @Operation(summary = "Find a channel by @handle, URL or id and check this connection can add it (owned or managed)")
    public DiscoveredAccountResponse lookup(@PathVariable UUID connectionId,
            @RequestParam @NotBlank @Size(max = 300) String channel) {
        return discoveryService.lookup(currentUserProvider.requireUserId(), connectionId, channel.trim());
    }

    @PostMapping("/select")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add the selected accounts and queue their initial synchronisation")
    public AccountSelectionResponse select(@PathVariable UUID connectionId,
            @Valid @RequestBody AccountSelectionRequest request) {
        return discoveryService.select(currentUserProvider.requireUserId(), connectionId, request);
    }
}
