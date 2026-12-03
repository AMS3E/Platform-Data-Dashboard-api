package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.common.domain.AccountType;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record DiscoveredAccountResponse(String externalAccountId, AccountType accountType, String displayName,
        String handle, String avatarUrl, boolean eligible, String ineligibleReason, boolean alreadyAdded,
        UUID accountId, Set<String> availablePermissions, List<DiscoveredStatisticResponse> statistics) {
}
