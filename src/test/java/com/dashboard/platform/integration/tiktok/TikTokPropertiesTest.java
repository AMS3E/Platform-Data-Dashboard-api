package com.dashboard.platform.integration.tiktok;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.dashboard.platform.config.AppProperties;
import com.dashboard.platform.integration.tiktok.config.TikTokProperties;
import com.dashboard.platform.integration.tiktok.service.impl.TikTokIntegrationServiceImpl;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** TikTok settings as bound from the real application.yml: TIKTOK_* names, scopes and TikTok's redirect URI rules. */
class TikTokPropertiesTest {

    static final URI LOCAL = URI.create("http://localhost:3000");

    static TikTokProperties bind(Map<String, Object> environmentVariables) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        environment.getPropertySources().addFirst(new MapPropertySource("env", environmentVariables));
        return Binder.get(environment).bind("pdd.platforms.tiktok", TikTokProperties.class).get();
    }

    @Test
    void loginKitNamesScopesAndATunnelRedirectUri() throws IOException {
        TikTokProperties properties = bind(Map.of(
                "TIKTOK_CLIENT_KEY", "awtestclientkey1",
                "TIKTOK_CLIENT_SECRET", "secret",
                "TIKTOK_REDIRECT_URI", " https://abc-123.ngrok-free.app/api/integrations/tiktok/callback "));
        assertThat(properties.isConfigured()).isTrue();
        assertThat(properties.clientKey()).isEqualTo("awtestclientkey1");
        assertThat(properties.apiBaseUrl()).isEqualTo("https://open.tiktokapis.com");
        assertThat(properties.authorizeUrl()).isEqualTo("https://www.tiktok.com/v2/auth/authorize/");
        assertThat(properties.scopes()).containsExactly("user.info.basic", "user.info.profile", "user.info.stats",
                "video.list");
        assertThat(properties.requiredScopes()).containsExactly("user.info.basic", "user.info.stats", "video.list");
        URI redirect = properties.verifyRedirectUri(LOCAL);
        assertThat(redirect).hasToString("https://abc-123.ngrok-free.app/api/integrations/tiktok/callback");
        assertThat(TikTokProperties.isRelayed(redirect, LOCAL)).isTrue();
        assertThat(properties.toString()).doesNotContain("secret=secret").contains("clientSecret=***");
    }

    @Test
    void withoutARedirectUriThePublicOriginIsUsed() throws IOException {
        TikTokProperties properties = bind(Map.of());
        assertThat(properties.isConfigured()).isFalse();
        URI production = URI.create("https://dashboard.example.com");
        assertThat(properties.verifyRedirectUri(production))
                .hasToString("https://dashboard.example.com/api/integrations/tiktok/callback");
        assertThat(TikTokProperties.isRelayed(properties.verifyRedirectUri(production), production)).isFalse();
    }

    @Test
    void aTrailingSlashIsKeptExactlyAsRegistered() throws IOException {
        assertThat(bind(Map.of("TIKTOK_REDIRECT_URI", "https://dashboard.example.com/api/integrations/tiktok/callback/"))
                .verifyRedirectUri(LOCAL)).hasToString("https://dashboard.example.com/api/integrations/tiktok/callback/");
    }

    @Test
    void redirectUrisTikTokWouldRefuseOrThatMissTheCallbackStopTheStart() {
        for (String invalid : new String[] {
                "http://localhost:3000/api/integrations/tiktok/callback",
                "https://abc.ngrok-free.app/api/integrations/tiktok/callback?x=1",
                "https://abc.ngrok-free.app/api/integrations/tiktok/callback#top",
                "https://abc.ngrok-free.app/auth/callback",
                "abc.ngrok-free.app/api/integrations/tiktok/callback",
                "https://abc.ngrok-free.app/api/integrations/tiktok/callback/" + "x".repeat(520)}) {
            assertThatThrownBy(() -> bind(Map.of("TIKTOK_REDIRECT_URI", invalid)).verifyRedirectUri(LOCAL))
                    .as(invalid).isInstanceOf(IllegalStateException.class).hasMessageContaining("TIKTOK_REDIRECT_URI");
        }
    }

    @Test
    void signingInIsBlockedWithTheReasonUntilTheRedirectUriIsHttps() throws IOException {
        AppProperties local = new AppProperties(LOCAL, false, null);
        TikTokProperties withoutRedirect = bind(Map.of("TIKTOK_CLIENT_KEY", "key", "TIKTOK_CLIENT_SECRET", "secret"));
        assertThat(new TikTokIntegrationServiceImpl(withoutRedirect, null, local, Clock.systemUTC()).setupIssue())
                .hasValueSatisfying(issue -> assertThat(issue).contains("only https://")
                        .contains("http://localhost:3000/api/integrations/tiktok/callback").contains("TIKTOK_REDIRECT_URI"));
        TikTokProperties tunnel = bind(Map.of("TIKTOK_CLIENT_KEY", "key", "TIKTOK_CLIENT_SECRET", "secret",
                "TIKTOK_REDIRECT_URI", "https://abc.ngrok-free.app/api/integrations/tiktok/callback"));
        assertThat(new TikTokIntegrationServiceImpl(tunnel, null, local, Clock.systemUTC()).setupIssue()).isEmpty();
        // https but localhost: TikTok's portal refuses to save it ("localhost is not supported").
        for (String loopback : new String[] {"https://localhost:3000", "https://127.0.0.1:3000"}) {
            TikTokProperties local443 = bind(Map.of("TIKTOK_CLIENT_KEY", "key", "TIKTOK_CLIENT_SECRET", "secret",
                    "TIKTOK_REDIRECT_URI", loopback + "/api/integrations/tiktok/callback"));
            assertThat(new TikTokIntegrationServiceImpl(local443, null, local, Clock.systemUTC()).setupIssue())
                    .as(loopback).hasValueSatisfying(issue -> assertThat(issue)
                            .contains("does not accept a localhost redirect URI").contains("quick-tunnel"));
        }
        // Not configured at all: "not set up" says it already, no second message.
        assertThat(new TikTokIntegrationServiceImpl(bind(Map.of()), null, local, Clock.systemUTC()).setupIssue()).isEmpty();
    }
}
