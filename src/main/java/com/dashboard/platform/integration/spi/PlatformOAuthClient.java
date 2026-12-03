package com.dashboard.platform.integration.spi;

import com.dashboard.platform.integration.support.Pkce;
import java.net.URI;
import java.util.Optional;
import java.util.Set;

/** OAuth with the platform: consent URL, code exchange, refresh, inspection and revocation. */
public interface PlatformOAuthClient extends PlatformComponent {

    URI authorizationUrl(AuthorizationRequest request);

    /** Server-side code exchange with the client secret (and PKCE verifier when used). Includes the identity. */
    TokenSet exchangeCode(AuthorizationCallback callback);

    /** Empty when the platform has no refresh mechanism (Meta). */
    Optional<TokenSet> refresh(TokenSet current);

    /** Best effort; failures are logged by the implementation and never thrown. */
    void revoke(TokenSet tokens);

    boolean supportsPkce();

    /** The PKCE challenge sent with the consent URL: RFC 7636 S256 unless the platform encodes it differently (TikTok). */
    default String codeChallenge(String verifier) {
        return Pkce.s256Challenge(verifier);
    }

    /** Scopes requested at connect time. */
    Set<String> requestedScopes();

    /** Subset of the requested scopes without which the connection is INSUFFICIENT_SCOPE. */
    Set<String> requiredScopes();

    /** Some platforms (TikTok) require a trailing slash on the registered redirect URI. */
    default boolean redirectUriHasTrailingSlash() {
        return false;
    }

    /**
     * A redirect URI configured for this platform, used instead of the one derived from PUBLIC_BASE_URL (Facebook:
     * FACEBOOK_REDIRECT_URI, checked at startup). Empty by default.
     */
    default Optional<URI> configuredRedirectUri() {
        return Optional.empty();
    }

    /**
     * Why owners cannot sign in yet although the client credentials are set (TikTok: the redirect URI is not https,
     * which TikTok refuses), in words for the administrator; empty when signing in can start.
     */
    default Optional<String> setupIssue() {
        return Optional.empty();
    }

    /** Whether the owner can connect with a token created on the platform's own site (Facebook: a system user). */
    default boolean acceptsProvidedTokens() {
        return false;
    }

    /**
     * Checks a token the owner created on the platform's own site instead of signing in here (Facebook: a Business
     * system user token) and returns it with its identity. Throws a {@link PlatformContractException} whose message
     * tells the owner what to change when the token cannot be used.
     */
    default TokenSet acceptProvidedToken(SecretValue token) {
        throw new PlatformContractException("This platform cannot be connected with a token.", null, null);
    }
}
