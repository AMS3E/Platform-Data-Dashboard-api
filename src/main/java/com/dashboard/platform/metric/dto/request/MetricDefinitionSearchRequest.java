package com.dashboard.platform.metric.dto.request;

import com.dashboard.platform.common.domain.PlatformCode;
import java.util.Set;

public record MetricDefinitionSearchRequest(Set<PlatformCode> platform, Boolean includeDeprecated) {
}
