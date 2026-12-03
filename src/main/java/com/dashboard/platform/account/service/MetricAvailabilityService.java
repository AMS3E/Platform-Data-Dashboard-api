package com.dashboard.platform.account.service;

import com.dashboard.platform.account.dto.response.MetricCapabilityResponse;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import java.util.List;

/** Per-metric availability of an account: what the platform provides, how far it is stored, and why not. */
public interface MetricAvailabilityService {

    /** A daily metric without any value other than zero for this many days counts as inactive. */
    int INACTIVE_AFTER_DAYS = 90;

    List<MetricCapabilityResponse> availability(PlatformAccount account, AccountContext context,
            AccountSyncStatusResponse status);
}
