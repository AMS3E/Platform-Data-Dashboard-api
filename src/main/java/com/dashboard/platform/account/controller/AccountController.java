package com.dashboard.platform.account.controller;

import org.springdoc.core.annotations.ParameterObject;
import com.dashboard.platform.account.dto.request.AccountSearchRequest;
import com.dashboard.platform.account.dto.request.PublicAccountRequest;
import com.dashboard.platform.account.dto.response.AccountDetailResponse;
import com.dashboard.platform.account.dto.response.AccountResponse;
import com.dashboard.platform.account.dto.response.AccountSummaryResponse;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
@RequiredArgsConstructor
@Tag(name = "Accounts")
public class AccountController {

    private final PlatformAccountService accountService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "List accounts (scope=ALL shows every user's account metadata; requires account:read-all)")
    public PageResponse<AccountResponse> list(@Valid @ParameterObject @ModelAttribute AccountSearchRequest request,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return accountService.list(currentUserProvider.require(), request, pageable);
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Counts of the caller's accounts by status, overall and per platform (removed accounts excluded; "
            + "every platform and every status is listed, zero included)")
    public AccountSummaryResponse summary() {
        return accountService.summarize(currentUserProvider.requireUserId());
    }

    @PostMapping("/public")
    @PreAuthorize("hasAuthority('integration:manage')")
    @Operation(summary = "Track a public YouTube channel with the API key (stats kept at most 30 days)")
    public ResponseEntity<AccountResponse> addPublic(@Valid @RequestBody PublicAccountRequest request) {
        AccountResponse created = accountService.addPublic(currentUserProvider.requireUserId(), request);
        return ResponseEntity.created(URI.create("/api/accounts/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('analytics:read')")
    @Operation(summary = "Account detail with capabilities and platform data policy")
    public AccountDetailResponse get(@PathVariable UUID id) {
        return accountService.get(currentUserProvider.requireUserId(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('integration:manage')")
    @Operation(summary = "Remove an account (purgeData also deletes its stored metrics)")
    public void remove(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean purgeData) {
        accountService.remove(currentUserProvider.requireUserId(), id, purgeData);
    }
}
