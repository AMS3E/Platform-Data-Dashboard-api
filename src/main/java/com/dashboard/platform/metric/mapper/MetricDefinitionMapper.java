package com.dashboard.platform.metric.mapper;

import com.dashboard.platform.common.mapper.CentralMapperConfig;
import com.dashboard.platform.metric.dto.response.MetricDefinitionResponse;
import com.dashboard.platform.metric.entity.MetricDefinition;
import java.util.List;
import org.mapstruct.Mapper;

@Mapper(config = CentralMapperConfig.class)
public interface MetricDefinitionMapper {

    MetricDefinitionResponse toResponse(MetricDefinition definition);

    List<MetricDefinitionResponse> toResponses(List<MetricDefinition> definitions);
}
