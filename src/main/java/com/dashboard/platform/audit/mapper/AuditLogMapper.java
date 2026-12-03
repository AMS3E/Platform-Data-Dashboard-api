package com.dashboard.platform.audit.mapper;

import com.dashboard.platform.audit.dto.response.AuditLogResponse;
import com.dashboard.platform.audit.repository.AuditLogView;
import com.dashboard.platform.common.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class, uses = AuditDetailsCodec.class)
public interface AuditLogMapper {

    @Mapping(target = "id", source = "log.id")
    @Mapping(target = "occurredAt", source = "log.occurredAt")
    @Mapping(target = "actorType", source = "log.actorType")
    @Mapping(target = "actorUserId", source = "log.actorUserId")
    @Mapping(target = "actorDisplayName", source = "actorDisplayName")
    @Mapping(target = "action", source = "log.action")
    @Mapping(target = "targetType", source = "log.targetType")
    @Mapping(target = "targetId", source = "log.targetId")
    @Mapping(target = "outcome", source = "log.outcome")
    @Mapping(target = "details", source = "log.details")
    AuditLogResponse toResponse(AuditLogView view);
}
