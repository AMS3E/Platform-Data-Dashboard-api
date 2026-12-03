package com.dashboard.platform.metric.service.impl;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.BadRequestException;
import com.dashboard.platform.metric.dto.request.MetricDefinitionSearchRequest;
import com.dashboard.platform.metric.dto.response.MetricDefinitionResponse;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.mapper.MetricDefinitionMapper;
import com.dashboard.platform.metric.repository.MetricDefinitionRepository;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MetricDefinitionServiceImpl implements MetricDefinitionService {

    private final MetricDefinitionRepository repository;
    private final MetricDefinitionMapper mapper;

    /** The catalogue is small and seeded; an in-memory copy per platform avoids repeated queries during syncs. */
    private final Map<PlatformCode, Map<String, MetricDefinition>> cache = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public List<MetricDefinitionResponse> list(MetricDefinitionSearchRequest request) {
        Set<PlatformCode> platforms = request.platform() == null || request.platform().isEmpty()
                ? EnumSet.allOf(PlatformCode.class) : request.platform();
        boolean includeDeprecated = Boolean.TRUE.equals(request.includeDeprecated());
        return mapper.toResponses(repository.findByPlatformInOrderByPlatformAscDisplayOrderAsc(platforms).stream()
                .filter(d -> includeDeprecated || !d.isDeprecated()).toList());
    }

    @Override
    public Map<String, MetricDefinition> definitionsByCode(PlatformCode platform) {
        return cache.computeIfAbsent(platform, p -> {
            Map<String, MetricDefinition> map = new LinkedHashMap<>();
            repository.findByPlatformOrderByDisplayOrderAsc(p).forEach(d -> map.put(d.getCode(), d));
            return Map.copyOf(map);
        });
    }

    @Override
    public Optional<MetricDefinition> find(PlatformCode platform, String code) {
        return Optional.ofNullable(definitionsByCode(platform).get(code));
    }

    @Override
    public MetricDefinition require(PlatformCode platform, String code) {
        return find(platform, code).orElseThrow(() -> new BadRequestException("unknown-metric",
                "Unknown metric '" + code + "' for " + platform.displayName() + "."));
    }

    @Override
    public List<MetricDefinition> headlineMetrics(PlatformCode platform) {
        return definitionsByCode(platform).values().stream()
                .filter(d -> d.isHeadline() && !d.isDeprecated())
                .sorted(java.util.Comparator.comparingInt(MetricDefinition::getDisplayOrder))
                .toList();
    }
}
