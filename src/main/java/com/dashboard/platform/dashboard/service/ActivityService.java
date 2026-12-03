package com.dashboard.platform.dashboard.service;

import com.dashboard.platform.dashboard.dto.response.ActivityItemResponse;
import java.util.List;
import java.util.UUID;

/** The signed-in user's recent activity: connections, accounts, token refreshes and synchronisation results. */
public interface ActivityService {

    List<ActivityItemResponse> recent(UUID ownerUserId, int limit);
}
