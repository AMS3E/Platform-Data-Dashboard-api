package com.dashboard.platform.platform.service;

import com.dashboard.platform.platform.dto.response.IntegrationResponse;
import java.util.List;
import java.util.UUID;

/** Supported platforms with per-user connection and account summaries (Connected Platforms page). */
public interface PlatformCatalogService {

    List<IntegrationResponse> listIntegrations(UUID ownerUserId);
}
