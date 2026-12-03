package com.dashboard.platform.account.service;

import java.util.UUID;

/**
 * Keeps authorized accounts on a working sign-in, for platforms whose accounts have credentials of their own derived
 * from a sign-in (Facebook Pages). Other platforms are left unchanged. Only the connections and accounts of the
 * connection's owner are ever considered.
 */
public interface AccountAccessService {

    /**
     * After a successful sign-in: renews the credential of every account linked to the connection that the platform
     * still lists, restores accounts waiting for re-authorization, and brings back the owner's accounts stranded on a
     * sign-in that no longer works when this one lists them. An account the connection no longer lists moves to
     * another active sign-in of the owner that lists it, or is marked as missing permission.
     */
    AccessUpdate renewAfterAuthorization(UUID connectionId);

    /**
     * After a connection was disconnected (without deleting data): moves each of its accounts to another active
     * sign-in of the same owner that lists it. Accounts no other sign-in can read stay waiting for re-authorization.
     */
    AccessUpdate moveFromDisconnected(UUID connectionId, UUID ownerUserId);

    /**
     * Counts of accounts whose credential was renewed in place, that moved to another connection or were restored,
     * and that lost access.
     */
    record AccessUpdate(int renewed, int relinked, int lost) {

        public static final AccessUpdate NONE = new AccessUpdate(0, 0, 0);
    }
}
