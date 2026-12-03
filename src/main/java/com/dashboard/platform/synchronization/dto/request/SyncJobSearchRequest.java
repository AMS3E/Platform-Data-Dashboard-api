package com.dashboard.platform.synchronization.dto.request;

import com.dashboard.platform.account.dto.AccountScope;
import com.dashboard.platform.synchronization.entity.SyncStatus;
import java.util.Set;
import java.util.UUID;

public record SyncJobSearchRequest(UUID accountId, Set<SyncStatus> status, AccountScope scope) {
}
