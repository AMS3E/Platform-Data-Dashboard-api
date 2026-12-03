package com.dashboard.platform.authentication.service;

import com.dashboard.platform.authentication.dto.request.ChangePasswordRequest;
import com.dashboard.platform.authentication.dto.request.LoginRequest;
import com.dashboard.platform.authentication.dto.request.RegisterRequest;
import com.dashboard.platform.authentication.dto.response.CurrentUserResponse;
import com.dashboard.platform.common.util.ClientInfo;
import java.util.UUID;

/** Application sign-in (Spring Security + JWT). Completely separate from external platform OAuth. */
public interface AuthService {

    CurrentUserResponse register(RegisterRequest request);

    AuthSession login(LoginRequest request, ClientInfo client);

    AuthSession refresh(String rawRefreshToken, ClientInfo client);

    void logout(String rawRefreshToken);

    CurrentUserResponse currentUser(UUID userId);

    /** Changes the password and revokes every other session; the caller's current session stays valid. */
    void changePassword(UUID userId, ChangePasswordRequest request, String currentRawRefreshToken);
}
