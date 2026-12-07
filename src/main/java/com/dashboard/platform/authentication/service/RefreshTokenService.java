package com.dashboard.platform.authentication.service;

import com.dashboard.platform.authentication.entity.RefreshTokenRevocationReason;
import com.dashboard.platform.authentication.entity.User;
import com.dashboard.platform.common.util.ClientInfo;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenService {

    /**
     * Issues a token in {@code familyId}, or in a new family when {@code familyId} is null (new sign-in).
     * Rotation keeps the family's {@code persistent} choice.
     */
    IssuedRefreshToken issue(User user, UUID familyId, boolean persistent, ClientInfo client);

    /**
     * Rotates a refresh token. Reuse of an already-rotated token outside the grace period revokes the family.
     *
     * @throws com.dashboard.platform.common.exception.UnauthorizedException when the token is not usable
     */
    RotationResult rotate(String rawToken, ClientInfo client);

    /** Revokes the family of the given raw token (logout). Unknown tokens are ignored. */
    void revokeFamily(String rawToken, RefreshTokenRevocationReason reason);

    void revokeAllForUser(UUID userId, UUID exceptFamilyId, RefreshTokenRevocationReason reason);

    Optional<UUID> familyOf(String rawToken);

    int purgeExpired(Instant cutoff);
}
