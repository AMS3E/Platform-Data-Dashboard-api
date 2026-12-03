package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.PlatformCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

public record AccountResponse(UUID id, PlatformCode platform, AccountType accountType, AccessMode accessMode,
        String externalAccountId, String displayName, String handle, String avatarUrl, AccountStatus status,
        String statusReason, Set<String> availablePermissions, UUID connectionId, String reportingTimezone,
        Instant lastSuccessfulSyncAt, LocalDate historyAvailableFrom, LocalDate dataAvailableThrough, Instant createdAt,
        AccountOwnerResponse owner, String description, String countryCode, LocalDate platformCreatedOn) {
}
