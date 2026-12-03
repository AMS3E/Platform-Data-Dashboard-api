package com.dashboard.platform.authentication.service;

import com.dashboard.platform.authentication.entity.User;

/** Outcome of a successful refresh-token rotation. */
public record RotationResult(User user, IssuedRefreshToken next) {
}
