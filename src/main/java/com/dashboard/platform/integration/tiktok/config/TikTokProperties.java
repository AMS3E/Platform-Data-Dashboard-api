package com.dashboard.platform.integration.tiktok.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * TikTok Login Kit for Web + Display API (v2) settings, from an app on developers.tiktok.com.
 *
 * @param clientKey       TIKTOK_CLIENT_KEY (the app's or sandbox's client key)
 * @param clientSecret    TIKTOK_CLIENT_SECRET; also the key TikTok signs webhooks with
 * @param redirectUri     optional TIKTOK_REDIRECT_URI. TikTok accepts only absolute {@code https} redirect URIs, so a
 *                        dashboard on {@code http://localhost} registers a tunnel URL here (for example ngrok); the
 *                        callback that arrives there is relayed to PUBLIC_BASE_URL. Unset: PUBLIC_BASE_URL +
 *                        {@value #CALLBACK_PATH}. Checked at startup, see {@link #verifyRedirectUri(URI)}
 * @param scopes          scopes requested at sign-in; they must be enabled for the app in the developer portal
 * @param requiredScopes  scopes without which the connection is INSUFFICIENT_SCOPE
 * @param maxVideos       public videos read per account (20 per request); the summed views are recorded only when the
 *                        whole list fits
 * @param webhookTolerance how old a signed webhook may be (replay protection)
 */
@ConfigurationProperties(prefix = "pdd.platforms.tiktok")
public record TikTokProperties(String clientKey, String clientSecret, String redirectUri, String authorizeUrl,
        String apiBaseUrl, List<String> scopes, List<String> requiredScopes, int maxVideos, Duration webhookTolerance) {

    public static final String CALLBACK_PATH = "/api/integrations/tiktok/callback";
    public static final String SCOPE_BASIC = "user.info.basic";
    public static final String SCOPE_PROFILE = "user.info.profile";
    public static final String SCOPE_STATS = "user.info.stats";
    public static final String SCOPE_VIDEO_LIST = "video.list";
    /** TikTok's limit for one redirect URI. */
    static final int MAX_REDIRECT_URI_LENGTH = 512;

    public TikTokProperties {
        clientKey = trimToNull(clientKey);
        clientSecret = trimToNull(clientSecret);
        redirectUri = trimToNull(redirectUri);
        authorizeUrl = authorizeUrl == null || authorizeUrl.isBlank() ? "https://www.tiktok.com/v2/auth/authorize/" : authorizeUrl;
        apiBaseUrl = apiBaseUrl == null || apiBaseUrl.isBlank() ? "https://open.tiktokapis.com" : apiBaseUrl;
        scopes = scopes == null || scopes.isEmpty()
                ? List.of(SCOPE_BASIC, SCOPE_PROFILE, SCOPE_STATS, SCOPE_VIDEO_LIST) : List.copyOf(scopes);
        requiredScopes = requiredScopes == null || requiredScopes.isEmpty()
                ? List.of(SCOPE_BASIC, SCOPE_STATS, SCOPE_VIDEO_LIST) : List.copyOf(requiredScopes);
        maxVideos = maxVideos <= 0 ? 5000 : maxVideos;
        webhookTolerance = webhookTolerance == null || webhookTolerance.isNegative() || webhookTolerance.isZero()
                ? Duration.ofMinutes(5) : webhookTolerance;
    }

    public boolean isConfigured() {
        return clientKey != null && clientSecret != null;
    }

    /**
     * The redirect URI sent to TikTok. Unset TIKTOK_REDIRECT_URI: PUBLIC_BASE_URL + {@value #CALLBACK_PATH}. Set: it
     * must follow TikTok's rules (absolute {@code https}, no query string or fragment, under 512 characters) and end
     * with {@value #CALLBACK_PATH} (an optional trailing slash is kept), so the request reaches this dashboard's
     * callback; any host is allowed (a tunnel such as ngrok or the public domain). Throws for anything else.
     */
    public URI verifyRedirectUri(URI publicBaseUrl) {
        if (redirectUri == null) {
            return UriComponentsBuilder.fromUri(publicBaseUrl).replacePath(CALLBACK_PATH).replaceQuery(null)
                    .fragment(null).build().toUri();
        }
        URI configured;
        try {
            configured = URI.create(redirectUri).normalize();
        } catch (IllegalArgumentException e) {
            throw invalid("is not a valid URI");
        }
        if (!"https".equalsIgnoreCase(configured.getScheme()) || configured.getHost() == null) {
            throw invalid("must be an absolute https:// URI (TikTok accepts no other redirect URIs)");
        }
        if (configured.getRawQuery() != null || configured.getRawFragment() != null) {
            throw invalid("must not contain a query string or fragment");
        }
        if (redirectUri.length() >= MAX_REDIRECT_URI_LENGTH) {
            throw invalid("must be shorter than " + MAX_REDIRECT_URI_LENGTH + " characters");
        }
        String path = configured.getRawPath() == null ? "" : configured.getRawPath();
        if (!path.equals(CALLBACK_PATH) && !path.equals(CALLBACK_PATH + "/")) {
            throw invalid("must end with " + CALLBACK_PATH + " (the dashboard's callback), for example https://"
                    + "<your-ngrok-domain>" + CALLBACK_PATH);
        }
        return configured;
    }

    /** Whether the callback arrives on another host than PUBLIC_BASE_URL and is relayed there (a tunnel). */
    public static boolean isRelayed(URI redirectUri, URI publicBaseUrl) {
        return !authority(redirectUri).equals(authority(publicBaseUrl));
    }

    /** host:port in lower case, with the scheme's default port filled in. */
    public static String authority(URI uri) {
        int port = uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        return (uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT)) + ":" + port;
    }

    private IllegalStateException invalid(String problem) {
        return new IllegalStateException("TIKTOK_REDIRECT_URI " + problem + " (it is " + redirectUri + "). Register "
                + "the same URI under Login Kit > Web > Redirect URI in the TikTok developer portal, or leave "
                + "TIKTOK_REDIRECT_URI empty to use PUBLIC_BASE_URL + " + CALLBACK_PATH + ".");
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "TikTokProperties[clientKey=" + clientKey + ", clientSecret=***, redirectUri=" + redirectUri
                + ", apiBaseUrl=" + apiBaseUrl + "]";
    }
}
