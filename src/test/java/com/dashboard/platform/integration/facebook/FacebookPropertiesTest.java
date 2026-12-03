package com.dashboard.platform.integration.facebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.integration.facebook.config.FacebookProperties;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** Facebook settings as bound from the real application.yml: FACEBOOK_* names, META_* fallback, version, redirect URI. */
class FacebookPropertiesTest {

    static final URI PUBLIC_BASE_URL = URI.create("http://localhost:3000");

    static FacebookProperties bind(Map<String, Object> environmentVariables) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        environment.getPropertySources().addFirst(new MapPropertySource("env", environmentVariables));
        return Binder.get(environment).bind("pdd.platforms.facebook", FacebookProperties.class).get();
    }

    @Test
    void facebookNamesAreReadAndTheRedirectUriMatchesThePublicOrigin() throws IOException {
        FacebookProperties properties = bind(Map.of(
                "FACEBOOK_APP_ID", "962010876736968",
                "FACEBOOK_APP_SECRET", "fb-secret",
                "FACEBOOK_REDIRECT_URI", "http://localhost:3000/api/integrations/facebook/callback",
                "META_GRAPH_API_VERSION", "v27.0"));
        assertThat(properties.isConfigured()).isTrue();
        assertThat(properties.appId()).isEqualTo("962010876736968");
        assertThat(properties.appSecret()).isEqualTo("fb-secret");
        assertThat(properties.apiVersion()).isEqualTo("v27.0");
        assertThat(properties.usesLoginForBusiness()).isFalse();
        assertThat(properties.verifyRedirectUri(PUBLIC_BASE_URL))
                .isEqualTo(URI.create("http://localhost:3000/api/integrations/facebook/callback"));
        assertThat(properties.toString()).doesNotContain("fb-secret");
        assertThat(properties.maxPosts()).isEqualTo(500);
        assertThat(bind(Map.of("FACEBOOK_MAX_POSTS", "50")).maxPosts()).isEqualTo(50);
    }

    @Test
    void olderMetaNamesStillWorkAndFacebookNamesWin() throws IOException {
        FacebookProperties legacy = bind(Map.of("META_APP_ID", "meta-id", "META_APP_SECRET", "meta-secret",
                "META_LOGIN_CONFIG_ID", "123456789"));
        assertThat(legacy.appId()).isEqualTo("meta-id");
        assertThat(legacy.appSecret()).isEqualTo("meta-secret");
        assertThat(legacy.loginConfigId()).isEqualTo("123456789");
        assertThat(legacy.apiVersion()).isEqualTo(FacebookProperties.DEFAULT_API_VERSION);

        FacebookProperties both = bind(Map.of("FACEBOOK_APP_ID", "fb-id", "META_APP_ID", "meta-id",
                "META_APP_SECRET", "meta-secret", "FACEBOOK_GRAPH_API_VERSION", "26.0", "META_GRAPH_API_VERSION", "v25.0"));
        assertThat(both.appId()).isEqualTo("fb-id");
        assertThat(both.appSecret()).isEqualTo("meta-secret");
        assertThat(both.apiVersion()).isEqualTo("v26.0");

        assertThat(bind(Map.of()).isConfigured()).isFalse();
        assertThat(bind(Map.of("FACEBOOK_APP_ID", "  ", "FACEBOOK_APP_SECRET", "")).isConfigured()).isFalse();
    }

    @Test
    void aRedirectUriOtherThanTheDashboardCallbackIsRefused() throws IOException {
        for (String wrong : new String[] {"http://localhost:3001/api/integrations/facebook/callback",
                "http://localhost:3000/api/integrations/facebook/callback/",
                "http://localhost:3000/api/auth/facebook/callback"}) {
            FacebookProperties properties = bind(Map.of("FACEBOOK_REDIRECT_URI", wrong));
            assertThatThrownBy(() -> properties.verifyRedirectUri(PUBLIC_BASE_URL))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("http://localhost:3000/api/integrations/facebook/callback");
        }
        // Unset: the redirect URI is derived from PUBLIC_BASE_URL.
        assertThat(bind(Map.of()).verifyRedirectUri(URI.create("https://dash.example.com")))
                .isEqualTo(URI.create("https://dash.example.com/api/integrations/facebook/callback"));
    }

    @Test
    void theHttpsFormOfTheCallbackIsAcceptedOnAnHttpDashboardAndNothingElse() throws IOException {
        // Meta enforces HTTPS redirect URIs; the dashboard itself stays on http://localhost:3000.
        FacebookProperties https = bind(Map.of(
                "FACEBOOK_REDIRECT_URI", "https://localhost:3000/api/integrations/facebook/callback"));
        assertThat(https.verifyRedirectUri(PUBLIC_BASE_URL))
                .isEqualTo(URI.create("https://localhost:3000/api/integrations/facebook/callback"));

        for (String wrong : new String[] {"https://localhost:3443/api/integrations/facebook/callback",
                "https://127.0.0.1:3000/api/integrations/facebook/callback",
                "https://localhost:3000/api/facebook/connect/callback",
                "http:https://localhost:3000/api/facebook/connect/callback"}) {
            FacebookProperties properties = bind(Map.of("FACEBOOK_REDIRECT_URI", wrong));
            assertThatThrownBy(() -> properties.verifyRedirectUri(PUBLIC_BASE_URL))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("http://localhost:3000/api/integrations/facebook/callback or "
                            + "https://localhost:3000/api/integrations/facebook/callback");
        }
        // Never the other way round: an https dashboard does not send Facebook back over plain http.
        FacebookProperties downgrade = bind(Map.of(
                "FACEBOOK_REDIRECT_URI", "http://dash.example.com/api/integrations/facebook/callback"));
        assertThatThrownBy(() -> downgrade.verifyRedirectUri(URI.create("https://dash.example.com")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(" or http");
    }

    @Test
    void anInvalidGraphApiVersionStopsTheBinding() {
        assertThatThrownBy(() -> bind(Map.of("FACEBOOK_GRAPH_API_VERSION", "latest")))
                .isInstanceOf(BindException.class)
                .rootCause().hasMessageContaining("v27.0");
    }
}
