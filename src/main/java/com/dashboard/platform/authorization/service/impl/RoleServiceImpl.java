package com.dashboard.platform.authorization.service.impl;

import com.dashboard.platform.authorization.Permissions;
import com.dashboard.platform.authorization.dto.response.RoleResponse;
import com.dashboard.platform.authorization.entity.Role;
import com.dashboard.platform.authorization.mapper.RoleMapper;
import com.dashboard.platform.authorization.repository.RoleRepository;
import com.dashboard.platform.authorization.service.RoleService;
import com.dashboard.platform.common.exception.BadRequestException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RoleServiceImpl implements RoleService {

    private final RoleRepository roleRepository;
    private final RoleMapper roleMapper;

    @Override
    public List<RoleResponse> listRoles() {
        return roleMapper.toResponses(roleRepository.findAllByOrderByIdAsc());
    }

    @Override
    public Set<Role> resolveRoles(Collection<String> codes) {
        Set<String> requested = codes.stream().map(String::trim).collect(Collectors.toSet());
        List<Role> roles = roleRepository.findByCodeIn(requested);
        if (roles.size() != requested.size()) {
            Set<String> found = roles.stream().map(Role::getCode).collect(Collectors.toSet());
            requested.removeAll(found);
            throw new BadRequestException("unknown-role", "Unknown role(s): " + String.join(", ", requested));
        }
        return new HashSet<>(roles);
    }

    @Override
    public Role defaultRole() {
        return roleRepository.findByCode(Permissions.ROLE_USER)
                .orElseThrow(() -> new IllegalStateException("Seed role USER is missing"));
    }

    @Override
    public Role adminRole() {
        return roleRepository.findByCode(Permissions.ROLE_ADMIN)
                .orElseThrow(() -> new IllegalStateException("Seed role ADMIN is missing"));
    }
}
