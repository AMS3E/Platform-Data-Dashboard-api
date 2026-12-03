package com.dashboard.platform.metric.service;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.dto.request.MetricDefinitionSearchRequest;
import com.dashboard.platform.metric.dto.response.MetricDefinitionResponse;
import com.dashboard.platform.metric.entity.MetricDefinition;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The metric catalogue (read-only, cached). */
public interface MetricDefinitionService {

    List<MetricDefinitionResponse> list(MetricDefinitionSearchRequest request);

    /** Definitions of one platform, keyed by metric code. */
    Map<String, MetricDefinition> definitionsByCode(PlatformCode platform);

    Optional<MetricDefinition> find(PlatformCode platform, String code);

    MetricDefinition require(PlatformCode platform, String code);

    List<MetricDefinition> headlineMetrics(PlatformCode platform);
}
