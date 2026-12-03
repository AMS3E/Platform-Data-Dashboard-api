package com.dashboard.platform.authorization.service;

import com.dashboard.platform.authorization.dto.response.RoleResponse;
import com.dashboard.platform.authorization.entity.Role;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface RoleService {

    List<RoleResponse> listRoles();

    /** Resolves role codes; unknown codes are rejected with a validation error. */
    Set<Role> resolveRoles(Collection<String> codes);

    /** Role assigned to self-registered users. */
    Role defaultRole();

    Role adminRole();
}
