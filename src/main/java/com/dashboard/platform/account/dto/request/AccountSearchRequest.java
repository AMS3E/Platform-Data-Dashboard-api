package com.dashboard.platform.account.dto.request;

import com.dashboard.platform.account.dto.AccountScope;
import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.common.domain.PlatformCode;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;

/**
 * Optional filters; empty means "all".
 *
 * @param connectionId only accounts added through these platform connections (one connection = one platform sign-in,
 *                     for example one Google account)
 * @param id           only these accounts (for example the ones just added); ids the caller cannot see are not listed
 */
public record AccountSearchRequest(Set<PlatformCode> platform, Set<AccountStatus> status, @Size(max = 100) String q,
        AccountScope scope, @Size(max = 50) Set<UUID> connectionId, @Size(max = 100) Set<UUID> id) {
}
