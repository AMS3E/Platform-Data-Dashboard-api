package com.dashboard.platform.synchronization.mapper;

import com.dashboard.platform.common.mapper.CentralMapperConfig;
import com.dashboard.platform.synchronization.dto.response.SyncJobResponse;
import com.dashboard.platform.synchronization.dto.response.SyncLogResponse;
import com.dashboard.platform.synchronization.entity.SyncJob;
import com.dashboard.platform.synchronization.entity.SyncLog;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface SyncJobMapper {

    @Mapping(target = "accountId", source = "platformAccountId")
    SyncJobResponse toResponse(SyncJob job);

    SyncLogResponse toLogResponse(SyncLog log);

    List<SyncLogResponse> toLogResponses(List<SyncLog> logs);
}
