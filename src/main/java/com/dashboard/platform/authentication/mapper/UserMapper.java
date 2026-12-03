package com.dashboard.platform.authentication.mapper;

import com.dashboard.platform.authentication.dto.request.RegisterRequest;
import com.dashboard.platform.authentication.dto.response.CurrentUserResponse;
import com.dashboard.platform.authentication.dto.response.UserSummaryResponse;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.authorization.entity.Permission;
import com.dashboard.platform.authorization.entity.Role;
import com.dashboard.platform.common.mapper.CentralMapperConfig;
import com.dashboard.platform.security.AuthenticatedUser;
import java.time.Instant;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

/** Entity ↔ DTO mapping for users. The password hash is never mapped to any response. */
@Mapper(config = CentralMapperConfig.class)
public interface UserMapper {

    @Mapping(target = "roles", source = "roles", qualifiedByName = "roleCodes")
    @Mapping(target = "permissions", source = "roles", qualifiedByName = "permissionCodes")
    CurrentUserResponse toCurrentUserResponse(User user);

    @Mapping(target = "roles", source = "user.roles", qualifiedByName = "roleCodes")
    @Mapping(target = "locked", expression = "java(user.isLockedAt(now))")
    UserSummaryResponse toUserSummaryResponse(User user, @Context Instant now);

    @Mapping(target = "roles", source = "roles", qualifiedByName = "roleCodes")
    @Mapping(target = "permissions", source = "roles", qualifiedByName = "permissionCodes")
    AuthenticatedUser toAuthenticatedUser(User user);

    /**
     * Request → entity. Server-managed fields (id, password hash, status, counters, roles, timestamps)
     * are set by the service, so unmapped targets are intentionally ignored for this method only.
     */
    @BeanMapping(unmappedTargetPolicy = ReportingPolicy.IGNORE)
    @Mapping(target = "email", expression = "java(normalizeEmail(request.email()))")
    @Mapping(target = "displayName", expression = "java(request.displayName().trim())")
    User toEntity(RegisterRequest request);

    @Named("roleCodes")
    default Set<String> roleCodes(Set<Role> roles) {
        return roles.stream().map(Role::getCode).collect(Collectors.toCollection(TreeSet::new));
    }

    @Named("permissionCodes")
    default Set<String> permissionCodes(Set<Role> roles) {
        return roles.stream().flatMap(r -> r.getPermissions().stream())
                .map(Permission::getCode).collect(Collectors.toCollection(TreeSet::new));
    }

    /** Only used where named explicitly: MapStruct would otherwise apply any String→String method to every String field. */
    @Named("normalizeEmail")
    default String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
