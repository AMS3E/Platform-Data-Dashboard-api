package com.dashboard.platform.account.service;

import com.dashboard.platform.account.dto.request.AccountSelectionRequest;
import com.dashboard.platform.account.dto.response.AccountSelectionResponse;
import com.dashboard.platform.account.dto.response.DiscoveredAccountResponse;
import java.util.List;
import java.util.UUID;

/** Discovers the accounts a connection can access and adds the ones the user selects. */
public interface PlatformAccountDiscoveryService {

    List<DiscoveredAccountResponse> discover(UUID ownerUserId, UUID connectionId);

    AccountSelectionResponse select(UUID ownerUserId, UUID connectionId, AccountSelectionRequest request);

    /**
     * Finds one channel by handle, URL or id and checks, with this connection's authorization, whether it can be added
     * (a channel the sign-in owns or manages). Google lists only owned channels, so managed ones are found this way.
     */
    DiscoveredAccountResponse lookup(UUID ownerUserId, UUID connectionId, String channel);
}
