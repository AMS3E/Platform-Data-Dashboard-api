package com.dashboard.platform.authentication.service;

import com.dashboard.platform.authentication.dto.request.UpdateUserRolesRequest;
import com.dashboard.platform.authentication.dto.request.UpdateUserStatusRequest;
import com.dashboard.platform.authentication.dto.request.UserSearchRequest;
import com.dashboard.platform.authentication.dto.response.UserSummaryResponse;
import com.dashboard.platform.common.response.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** Administrator operations on users (requires {@code user:manage}). */
public interface UserAdministrationService {

    PageResponse<UserSummaryResponse> search(UserSearchRequest request, Pageable pageable);

    UserSummaryResponse get(UUID userId);

    UserSummaryResponse updateStatus(UUID userId, UpdateUserStatusRequest request, UUID actorId);

    UserSummaryResponse updateRoles(UUID userId, UpdateUserRolesRequest request, UUID actorId);
}
