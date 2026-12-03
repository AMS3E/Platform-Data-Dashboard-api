package com.dashboard.platform.integration.facebook;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.dashboard.platform.integration.facebook.FacebookIntegrationFlowTest.graphJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * FACEBOOK_REDIRECT_URI set to the https:// form of the callback while the dashboard (PUBLIC_BASE_URL) stays on
 * http://localhost:3000: Facebook's dialog and the code exchange both use the https URI, and the browser is sent back
 * to the http dashboard. Other platforms keep the redirect URI derived from PUBLIC_BASE_URL.
 * <p>
 * Its settings need a Spring context of its own; it is closed afterwards so its connection pool does not count
 * against the shared test database's connection limit for the rest of the suite.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FacebookHttpsRedirectTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String APP_SECRET = "https-test-secret";
    static final String HTTPS_CALLBACK = "https://localhost:3000/api/integrations/facebook/callback";
    static final String GRAPH = "/v27.0";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void facebook(DynamicPropertyRegistry registry) {
        registry.add("pdd.platforms.facebook.app-id", () -> "https-test-app");
        registry.add("pdd.platforms.facebook.app-secret", () -> APP_SECRET);
        registry.add("pdd.platforms.facebook.redirect-uri", () -> HTTPS_CALLBACK);
        registry.add("pdd.platforms.facebook.dialog-base-url", WIREMOCK::baseUrl);
        registry.add("pdd.platforms.facebook.graph-base-url", WIREMOCK::baseUrl);
        registry.add("pdd.platforms.youtube.client-id", () -> "https-test-google-client");
        registry.add("pdd.platforms.youtube.client-secret", () -> "https-test-google-secret");
    }

    @BeforeEach
    void stubGraph() {
        WIREMOCK.resetAll();
        long later = Instant.now().plusSeconds(60L * 60 * 24 * 60).getEpochSecond();
        // The code exchange only works with the redirect URI the dialog received (Meta compares them exactly).
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token")).withQueryParam("code", equalTo("https-code"))
                .withQueryParam("redirect_uri", equalTo(HTTPS_CALLBACK))
                .willReturn(graphJson("{\"access_token\":\"EAA-short\",\"token_type\":\"bearer\",\"expires_in\":3600}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token"))
                .withQueryParam("fb_exchange_token", equalTo("EAA-short"))
                .willReturn(graphJson("{\"access_token\":\"EAA-long\",\"token_type\":\"bearer\",\"expires_in\":5183944}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).willReturn(graphJson("""
                {"data":{"app_id":"https-test-app","user_id":"30000000003","is_valid":true,"expires_at":%d,
                 "data_access_expires_at":%d}}""".formatted(later, later))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me")).willReturn(graphJson("{\"id\":\"30000000003\",\"name\":\"Owner\"}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/permissions")).willReturn(graphJson("""
                {"data":[{"permission":"pages_show_list","status":"granted"},
                         {"permission":"pages_read_engagement","status":"granted"},
                         {"permission":"read_insights","status":"granted"}]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).willReturn(graphJson("{\"data\":[]}")));
    }

    @Test
    void facebookUsesTheConfiguredHttpsRedirectAndTheBrowserReturnsToTheHttpDashboard() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("redirect_uri=" + HTTPS_CALLBACK)))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");
        assertThat(binding).isNotNull();

        // Facebook sends the browser to the https callback; the binding cookie belongs to the host, so it comes along.
        String location = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/callback")
                        .secure(true).param("state", state).param("code", "https-code").cookie(binding))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");

        assertThat(location).startsWith("http://localhost:3000/platforms/connections/").contains("result=connected");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/oauth/access_token"))
                .withQueryParam("redirect_uri", equalTo(HTTPS_CALLBACK)));
    }

    @Test
    void otherPlatformsKeepTheRedirectUriDerivedFromThePublicOrigin() throws Exception {
        Session session = registerAndLogin();
        // YouTube (Google sign-in, configured above) keeps PUBLIC_BASE_URL + its callback path.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString(
                        "redirect_uri=http://localhost:3000/api/integrations/youtube/callback")));
    }
}
