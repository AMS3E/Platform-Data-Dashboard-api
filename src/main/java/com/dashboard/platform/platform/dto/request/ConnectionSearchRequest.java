package com.dashboard.platform.platform.dto.request;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import java.util.Set;

/** Optional filters; empty means "all". */
public record ConnectionSearchRequest(Set<PlatformCode> platform, Set<ConnectionStatus> status) {
}
