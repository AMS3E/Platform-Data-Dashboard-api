package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * What a collector needs to know about an account. Credentials are supplied lazily (decrypted and refreshed on
 * demand) and are absent for public-only accounts.
 */
public record AccountContext(UUID accountId, String externalAccountId, String externalParentId,
        AccountType accountType, AccessMode accessMode, ZoneId reportingTimezone, Set<String> grantedScopes,
        Supplier<TokenSet> credentials) {

    public TokenSet requireCredentials() {
        if (credentials == null) {
            throw new TokenInvalidException("This account has no stored authorization.", false);
        }
        return credentials.get();
    }
}
