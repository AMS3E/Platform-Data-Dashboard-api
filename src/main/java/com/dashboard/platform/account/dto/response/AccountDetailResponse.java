package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import java.util.List;

public record AccountDetailResponse(AccountResponse account, ConnectionResponse connection,
        List<MetricCapabilityResponse> capabilities, DataPolicyResponse dataPolicy, AccountSyncStatusResponse syncStatus) {
}
