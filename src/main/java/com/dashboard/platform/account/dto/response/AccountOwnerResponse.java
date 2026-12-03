package com.dashboard.platform.account.dto.response;

import java.util.UUID;

/** The dashboard user who owns an account; only included in the administrators' all-accounts view. */
public record AccountOwnerResponse(UUID id, String email, String displayName) {
}
