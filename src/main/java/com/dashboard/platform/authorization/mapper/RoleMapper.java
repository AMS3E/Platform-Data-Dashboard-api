package com.dashboard.platform.authorization.mapper;

import com.dashboard.platform.authorization.dto.response.RoleResponse;
import com.dashboard.platform.authorization.entity.Permission;
import com.dashboard.platform.authorization.entity.Role;
import com.dashboard.platform.common.mapper.CentralMapperConfig;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

@Mapper(config = CentralMapperConfig.class)
public interface RoleMapper {

    @Mapping(target = "permissions", source = "permissions", qualifiedByName = "permissionCodes")
    RoleResponse toResponse(Role role);

    List<RoleResponse> toResponses(List<Role> roles);

    @Named("permissionCodes")
    default Set<String> permissionCodes(Set<Permission> permissions) {
        return permissions.stream().map(Permission::getCode).collect(Collectors.toCollection(TreeSet::new));
    }
}
