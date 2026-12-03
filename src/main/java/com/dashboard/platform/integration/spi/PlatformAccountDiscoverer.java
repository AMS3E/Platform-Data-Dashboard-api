package com.dashboard.platform.integration.spi;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Lists the accounts an authorization can access. */
public interface PlatformAccountDiscoverer extends PlatformComponent {

    List<DiscoveredAccount> discover(TokenSet connectionTokens);

    /**
     * Like {@link #discover(TokenSet)}, plus those of the {@code candidateIds} the authorization can also read
     * although it does not own them (for example YouTube channels the signed-in Google account manages). Platforms
     * without such access ignore the candidates.
     */
    default List<DiscoveredAccount> discover(TokenSet connectionTokens, Set<String> candidateIds) {
        return discover(connectionTokens);
    }

    /** Account-specific credentials obtained at selection time (Facebook Page tokens). */
    default Optional<TokenSet> accountCredentials(TokenSet connectionTokens, String externalAccountId) {
        return Optional.empty();
    }

    /**
     * True when each account has a credential of its own derived from a sign-in (Facebook Page tokens), so the
     * dashboard renews it after every sign-in and can move the account to another sign-in that manages it.
     */
    default boolean issuesAccountCredentials() {
        return false;
    }
}
