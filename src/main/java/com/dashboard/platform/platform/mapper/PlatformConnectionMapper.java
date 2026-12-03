package com.dashboard.platform.platform.mapper;

import com.dashboard.platform.common.mapper.CentralMapperConfig;
import com.dashboard.platform.platform.dto.response.ConnectionResponse;
import com.dashboard.platform.platform.entity.PlatformConnection;
import java.time.Instant;
import java.util.Set;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface PlatformConnectionMapper {

    @Mapping(target = "id", source = "connection.id")
    @Mapping(target = "platform", source = "connection.platform")
    @Mapping(target = "externalUserName", source = "connection.externalUserName")
    @Mapping(target = "status", source = "connection.status")
    @Mapping(target = "statusReason", source = "connection.statusReason")
    @Mapping(target = "grantedScopes", source = "connection.grantedScopes")
    @Mapping(target = "connectedAt", source = "connection.connectedAt")
    @Mapping(target = "lastValidatedAt", source = "connection.lastValidatedAt")
    @Mapping(target = "missingScopes", source = "missingScopes")
    @Mapping(target = "accountCount", source = "accountCount")
    @Mapping(target = "lastSuccessfulSyncAt", source = "lastSuccessfulSyncAt")
    @Mapping(target = "authorizationExpiresAt", source = "authorizationExpiresAt")
    ConnectionResponse toResponse(PlatformConnection connection, Set<String> missingScopes, long accountCount,
            Instant lastSuccessfulSyncAt, Instant authorizationExpiresAt);
}
