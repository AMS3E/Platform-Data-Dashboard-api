package com.dashboard.platform.integration.facebook.config;

import java.net.URI;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Meta Graph API settings (FACEBOOK_APP_ID / FACEBOOK_APP_SECRET; the older META_* names are read as a fallback).
 *
 * @param apiVersion    Graph API version (FACEBOOK_GRAPH_API_VERSION), for example {@code v27.0}; {@code 27.0} is
 *                      accepted too. Empty means v27.0, the current version in November 2026.
 * @param loginConfigId Facebook Login for Business configuration ID (FACEBOOK_LOGIN_CONFIG_ID). When set, the dialog
 *                      receives {@code config_id} instead of {@code scope}; leave empty to ask for the scopes.
 * @param redirectUri   optional FACEBOOK_REDIRECT_URI. Unset, the redirect URI is PUBLIC_BASE_URL + the callback path.
 *                      Set, it must be exactly that URI or, on an http:// PUBLIC_BASE_URL, its https:// form on the
 *                      same host, port and path (Meta enforces HTTPS redirect URIs); checked at startup, see
 *                      {@link #verifyRedirectUri(URI)}.
 */
@ConfigurationProperties(prefix = "pdd.platforms.facebook")
public record FacebookProperties(String appId, String appSecret, String apiVersion, String dialogBaseUrl,
        String graphBaseUrl, int maxPosts, String loginConfigId, String redirectUri) {

    public static final String DEFAULT_API_VERSION = "v27.0";
    /** Newest posts kept per Page (FACEBOOK_MAX_POSTS). */
    public static final int DEFAULT_MAX_POSTS = 500;
    public static final String CALLBACK_PATH = "/api/integrations/facebook/callback";
    private static final Pattern VERSION = Pattern.compile("v\\d{1,3}\\.\\d{1,2}");

    public FacebookProperties {
        appId = trimToNull(appId);
        appSecret = trimToNull(appSecret);
        loginConfigId = trimToNull(loginConfigId);
        redirectUri = trimToNull(redirectUri);
        apiVersion = normalizeVersion(apiVersion);
        dialogBaseUrl = dialogBaseUrl == null || dialogBaseUrl.isBlank() ? "https://www.facebook.com" : dialogBaseUrl;
        graphBaseUrl = graphBaseUrl == null || graphBaseUrl.isBlank() ? "https://graph.facebook.com" : graphBaseUrl;
        maxPosts = maxPosts <= 0 ? DEFAULT_MAX_POSTS : maxPosts;
    }

    public boolean isConfigured() {
        return appId != null && appSecret != null;
    }

    public boolean usesLoginForBusiness() {
        return loginConfigId != null;
    }

    /**
     * The OAuth redirect URI the dashboard sends to Facebook. Unset FACEBOOK_REDIRECT_URI: {@code PUBLIC_BASE_URL} +
     * {@value #CALLBACK_PATH}. Set: that URI, or its https:// form when PUBLIC_BASE_URL is http:// (same host, port
     * and path; the binding cookie belongs to the host, so it reaches the callback over https too, and the browser
     * then returns to PUBLIC_BASE_URL). Throws for anything else, because Facebook would redirect to a URL that does
     * not reach this dashboard's callback or to a host without the binding cookie.
     */
    public URI verifyRedirectUri(URI publicBaseUrl) {
        URI expected = UriComponentsBuilder.fromUri(publicBaseUrl).replacePath(CALLBACK_PATH).replaceQuery(null)
                .fragment(null).build().toUri();
        if (redirectUri == null) {
            return expected;
        }
        URI configured = URI.create(redirectUri).normalize();
        URI httpsForm = "http".equalsIgnoreCase(expected.getScheme())
                ? UriComponentsBuilder.fromUri(expected).scheme("https").build().toUri() : null;
        if (configured.equals(expected) || configured.equals(httpsForm)) {
            return configured;
        }
        throw new IllegalStateException("FACEBOOK_REDIRECT_URI is " + redirectUri + ", but this dashboard receives the "
                + "Facebook callback at " + expected + " (PUBLIC_BASE_URL + " + CALLBACK_PATH + ")"
                + (httpsForm == null ? "" : " or " + httpsForm) + ". Set FACEBOOK_REDIRECT_URI to "
                + (httpsForm == null ? expected : expected + " or " + httpsForm)
                + " (and register exactly that URI in the Meta app), change PUBLIC_BASE_URL, or leave "
                + "FACEBOOK_REDIRECT_URI empty.");
    }

    static String normalizeVersion(String version) {
        String value = trimToNull(version);
        if (value == null) {
            return DEFAULT_API_VERSION;
        }
        String withPrefix = value.startsWith("v") || value.startsWith("V") ? "v" + value.substring(1) : "v" + value;
        if (!VERSION.matcher(withPrefix).matches()) {
            throw new IllegalArgumentException("FACEBOOK_GRAPH_API_VERSION must look like v27.0, not '" + value + "'.");
        }
        return withPrefix;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "FacebookProperties[appId=" + appId + ", appSecret=***, apiVersion=" + apiVersion + "]";
    }
}
