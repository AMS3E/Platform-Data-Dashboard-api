package com.dashboard.platform.metric.repository;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.metric.entity.MetricDefinition;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MetricDefinitionRepository extends JpaRepository<MetricDefinition, Integer> {

    Optional<MetricDefinition> findByPlatformAndCode(PlatformCode platform, String code);

    List<MetricDefinition> findByPlatformInOrderByPlatformAscDisplayOrderAsc(Collection<PlatformCode> platforms);

    List<MetricDefinition> findByPlatformOrderByDisplayOrderAsc(PlatformCode platform);
}
