package com.dashboard.platform.integration.ga4;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import com.dashboard.platform.synchronization.scheduler.SyncWorker;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * End-to-end GA4 flow against WireMock stand-ins for Google OAuth, the Analytics Admin API v1beta and the Analytics
 * Data API v1beta. No real Google account, property or credential is used.
 */
class GoogleAnalyticsIntegrationFlowTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String PROPERTY_ID = "123456789";
    static final String OTHER_PROPERTY_ID = "987654321";
    static final ZoneId PROPERTY_ZONE = ZoneId.of("America/New_York");
    static final String DATA = "/data/v1beta/properties/" + PROPERTY_ID + ":runReport";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void platformUrls(DynamicPropertyRegistry registry) {
        String base = WIREMOCK.baseUrl();
        registry.add("pdd.platforms.google-analytics.client-id", () -> "test-google-client");
        registry.add("pdd.platforms.google-analytics.client-secret", () -> "test-google-secret");
        registry.add("pdd.platforms.google-analytics.authorize-url", () -> base + "/o/oauth2/v2/auth");
        registry.add("pdd.platforms.google-analytics.token-url", () -> base + "/token");
        registry.add("pdd.platforms.google-analytics.revoke-url", () -> base + "/revoke");
        registry.add("pdd.platforms.google-analytics.userinfo-url", () -> base + "/userinfo");
        registry.add("pdd.platforms.google-analytics.admin-api-base-url", () -> base + "/admin/v1beta");
        registry.add("pdd.platforms.google-analytics.data-api-base-url", () -> base + "/data/v1beta");
    }

    @Autowired
    SyncWorker syncWorker;

    LocalDate yesterday;

    @BeforeEach
    void stubGoogle() {
        WIREMOCK.resetAll();
        yesterday = LocalDate.now(PROPERTY_ZONE).minusDays(1);
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"ya29.ga-access","expires_in":3599,"refresh_token":"1//ga-refresh",
                         "scope":"openid email https://www.googleapis.com/auth/analytics.readonly","token_type":"Bearer"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/userinfo")).willReturn(okJson("""
                {"sub":"google-sub-ga","email":"analyst@example.com"}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/revoke")).willReturn(aResponse().withStatus(200)));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/accountSummaries")).willReturn(okJson("""
                {"accountSummaries":[{"name":"accountSummaries/111","account":"accounts/111","displayName":"Example Co",
                  "propertySummaries":[
                    {"property":"properties/%s","displayName":"Example Website","propertyType":"PROPERTY_TYPE_ORDINARY","parent":"accounts/111"},
                    {"property":"properties/%s","displayName":"Example App","propertyType":"PROPERTY_TYPE_ORDINARY","parent":"accounts/111"}]}]}"""
                .formatted(PROPERTY_ID, OTHER_PROPERTY_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/properties/" + PROPERTY_ID)).willReturn(okJson("""
                {"name":"properties/%s","displayName":"Example Website","timeZone":"America/New_York","currencyCode":"USD"}"""
                .formatted(PROPERTY_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/properties/" + OTHER_PROPERTY_ID)).willReturn(okJson("""
                {"name":"properties/%s","displayName":"Example App","timeZone":"Europe/Berlin","currencyCode":"EUR"}"""
                .formatted(OTHER_PROPERTY_ID))));

        String d1 = day(yesterday.minusDays(2));
        String d2 = day(yesterday.minusDays(1));
        String d3 = day(yesterday);
        // Additive daily metrics.
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).withRequestBody(matchingJsonPath("$.metrics[0].name", equalTo("sessions")))
                .withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("date")))
                .withRequestBody(matchingJsonPath("$.metrics[1].name"))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"}],
                         "metricHeaders":[{"name":"sessions","type":"TYPE_INTEGER"},{"name":"engagedSessions","type":"TYPE_INTEGER"},
                           {"name":"screenPageViews","type":"TYPE_INTEGER"},{"name":"eventCount","type":"TYPE_INTEGER"},
                           {"name":"keyEvents","type":"TYPE_INTEGER"},{"name":"userEngagementDuration","type":"TYPE_SECONDS"}],
                         "rows":[
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"200"},{"value":"120"},{"value":"600"},{"value":"3000"},{"value":"5"},{"value":"9000"}]},
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"220"},{"value":"130"},{"value":"650"},{"value":"3100"},{"value":"6"},{"value":"9500"}]},
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"240"},{"value":"140"},{"value":"700"},{"value":"3200"},{"value":"7"},{"value":"9900"}]}],
                         "rowCount":3,"metadata":{"currencyCode":"USD","timeZone":"America/New_York"}}"""
                        .formatted(d1, d2, d3))));
        // Non-additive daily metrics (users, rates).
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).withRequestBody(matchingJsonPath("$.metrics[0].name", equalTo("activeUsers")))
                .withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("date")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"}],
                         "metricHeaders":[{"name":"activeUsers"},{"name":"newUsers"},{"name":"engagementRate"},
                           {"name":"averageSessionDuration"},{"name":"bounceRate"},{"name":"totalUsers"}],
                         "rows":[
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"150"},{"value":"40"},{"value":"0.6"},{"value":"95.5"},{"value":"0.4"},{"value":"155"}]},
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"160"},{"value":"42"},{"value":"0.59"},{"value":"97.1"},{"value":"0.41"},{"value":"166"}]},
                           {"dimensionValues":[{"value":"%s"}],"metricValues":[{"value":"170"},{"value":"45"},{"value":"0.58"},{"value":"99.0"},{"value":"0.42"},{"value":"178"}]}],
                         "rowCount":3,"metadata":{}}""".formatted(d1, d2, d3))));
        // Sessions by default channel group.
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[1].name", equalTo("sessionDefaultChannelGroup")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"},{"name":"sessionDefaultChannelGroup"}],"metricHeaders":[{"name":"sessions"}],
                         "rows":[{"dimensionValues":[{"value":"%s"},{"value":"Organic Search"}],"metricValues":[{"value":"150"}]},
                                 {"dimensionValues":[{"value":"%s"},{"value":"Direct"}],"metricValues":[{"value":"90"}]}],
                         "rowCount":2,"metadata":{}}""".formatted(d3, d3))));
        // Sessions by source / medium, by landing page; events by name.
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[1].name", equalTo("sessionSourceMedium")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"},{"name":"sessionSourceMedium"}],"metricHeaders":[{"name":"sessions"}],
                         "rows":[{"dimensionValues":[{"value":"%s"},{"value":"google / organic"}],"metricValues":[{"value":"140"}]},
                                 {"dimensionValues":[{"value":"%s"},{"value":"(direct) / (none)"}],"metricValues":[{"value":"100"}]}],
                         "rowCount":2,"metadata":{}}""".formatted(d3, d3))));
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[1].name", equalTo("landingPage")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"},{"name":"landingPage"}],"metricHeaders":[{"name":"sessions"}],
                         "rows":[{"dimensionValues":[{"value":"%s"},{"value":"/"}],"metricValues":[{"value":"180"}]}],
                         "rowCount":1,"metadata":{}}""".formatted(d3))));
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[1].name", equalTo("eventName")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"date"},{"name":"eventName"}],"metricHeaders":[{"name":"eventCount"}],
                         "rows":[{"dimensionValues":[{"value":"%s"},{"value":"page_view"}],"metricValues":[{"value":"700"}]},
                                 {"dimensionValues":[{"value":"%s"},{"value":"purchase"}],"metricValues":[{"value":"7"}]}],
                         "rowCount":2,"metadata":{}}""".formatted(d3, d3))));
        // Audience (live, no date dimension).
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("country")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"country"}],"metricHeaders":[{"name":"activeUsers"}],
                         "rows":[{"dimensionValues":[{"value":"United States"}],"metricValues":[{"value":"420"}]},
                                 {"dimensionValues":[{"value":"Cambodia"}],"metricValues":[{"value":"130"}]}],
                         "rowCount":2,"metadata":{}}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("deviceCategory")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"deviceCategory"}],"metricHeaders":[{"name":"activeUsers"}],
                         "rows":[{"dimensionValues":[{"value":"mobile"}],"metricValues":[{"value":"380"}]},
                                 {"dimensionValues":[{"value":"desktop"}],"metricValues":[{"value":"170"}]}],
                         "rowCount":2,"metadata":{}}""")));
        // Exact-range totals (no dimensions): thresholded by Google Analytics.
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).withRequestBody(matchingJsonPath("$.dimensions", absent()))
                .willReturn(okJson("""
                        {"metricHeaders":[{"name":"activeUsers"}],"rows":[{"metricValues":[{"value":"777"}]}],"rowCount":1,
                         "metadata":{"subjectToThresholding":true}}""")));
        // Top pages.
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("pagePath")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"pagePath"},{"name":"pageTitle"}],
                         "metricHeaders":[{"name":"screenPageViews"},{"name":"activeUsers"}],
                         "rows":[{"dimensionValues":[{"value":"/"},{"value":"Home"}],"metricValues":[{"value":"5400"},{"value":"2100"}]},
                                 {"dimensionValues":[{"value":"/pricing"},{"value":"Pricing"}],"metricValues":[{"value":"1300"},{"value":"800"}]}],
                         "rowCount":2,"metadata":{}}""")));
    }

    static String day(LocalDate date) {
        return date.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    record Connected(Session session, UUID connectionId) {
    }

    Connected connect() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/google-analytics/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("analytics.readonly")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("code_challenge_method=S256")))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/google-analytics/callback")
                        .param("state", state).param("code", "ga-auth-code").cookie(binding))
                .andExpect(status().isFound())
                .andReturn();
        String location = callback.getResponse().getHeader("Location");
        assertThat(location).endsWith("/select?result=connected");
        return new Connected(session, UUID.fromString(location.replaceAll(".*/connections/([^/]+)/select.*", "$1")));
    }

    UUID addProperty(Connected connected) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + PROPERTY_ID + "')].displayName",
                        hasItem("Example Website")))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + PROPERTY_ID + "')].accountType",
                        hasItem("GA4_PROPERTY")));
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PROPERTY_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andReturn();
        return UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));
    }

    @Test
    void connectSelectSyncAndReadPropertyAnalytics() throws Exception {
        Connected connected = connect();
        String bearer = connected.session().bearer();
        UUID accountId = addProperty(connected);

        // Daily buckets follow the property's own reporting time zone.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.reportingTimezone").value("America/New_York"))
                .andExpect(jsonPath("$.account.handle").value("Example Co"));

        assertThat(syncWorker.runOnce()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(DATA)).withHeader("Authorization", equalTo("Bearer ya29.ga-access")));

        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'ga4.sessions' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForList("""
                SELECT m.dimension_value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'ga4.sessions_by_channel' AND m.platform_account_id = ? ORDER BY 1""", String.class, accountId))
                .containsExactly("Direct", "Organic Search");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'ga4.total_users' AND m.platform_account_id = ? AND m.period_start = ?""",
                java.math.BigDecimal.class, accountId, yesterday)).isEqualByComparingTo("178");
        assertThat(jdbcTemplate.queryForList("""
                SELECT d.code || '=' || m.dimension_value FROM account_metrics m
                JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code IN ('ga4.sessions_by_source_medium', 'ga4.sessions_by_landing_page', 'ga4.events_by_name')
                  AND m.platform_account_id = ? ORDER BY 1""", String.class, accountId))
                .containsExactly("ga4.events_by_name=page_view", "ga4.events_by_name=purchase",
                        "ga4.sessions_by_landing_page=/", "ga4.sessions_by_source_medium=(direct) / (none)",
                        "ga4.sessions_by_source_medium=google / organic");

        String from = yesterday.minusDays(6).toString();
        String to = yesterday.toString();
        // Sessions add up; active users come from Google Analytics for the exact range (never summed).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD")
                        .param("metrics", "ga4.sessions,ga4.active_users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.metricCode=='ga4.sessions')].current.value", hasItem(660.0)))
                .andExpect(jsonPath("$.items[?(@.metricCode=='ga4.active_users')].current.value", hasItem(777)))
                .andExpect(jsonPath("$.items[?(@.metricCode=='ga4.active_users')].current.flags[*]", hasItem("THRESHOLDED")));
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dateRanges[0].startDate", equalTo(from)))
                .withRequestBody(matchingJsonPath("$.dateRanges[0].endDate", equalTo(to)))
                .withRequestBody(matchingJsonPath("$.metrics[0].name", equalTo("activeUsers"))));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to).param("metrics", "ga4.active_users").param("granularity", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].points[6].value").value(170));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='/pricing')].metrics['ga4.page.views'].value",
                        hasItem(1300.0)))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='/pricing')].contentType", hasItem("WEB_PAGE")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("GOOGLE_ANALYTICS"));

        // Audience: queried live for the exact range, then served from the cache.
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId)
                            .header("Authorization", bearer).param("from", from).param("to", to))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.available").value(true))
                    .andExpect(jsonPath("$.breakdowns[0].key").value("country"))
                    .andExpect(jsonPath("$.breakdowns[0].metricLabel").value("Active users"))
                    .andExpect(jsonPath("$.breakdowns[0].rows[0].label").value("United States"))
                    .andExpect(jsonPath("$.breakdowns[0].rows[0].value").value(420))
                    .andExpect(jsonPath("$.breakdowns[1].rows[0].label").value("Mobile"));
        }
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(DATA))
                .withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("country")))
                .withRequestBody(matchingJsonPath("$.dateRanges[0].startDate", equalTo(from))));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId)
                        .header("Authorization", bearer).param("from", to).param("to", from))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRemovedPropertyComesBackWithItsHistoryWhenAddedAgain() throws Exception {
        Connected connected = connect();
        String bearer = connected.session().bearer();
        UUID accountId = addProperty(connected);
        syncWorker.runOnce();
        String countRows = "SELECT count(*) FROM account_metrics WHERE platform_account_id = ?";
        Integer stored = jdbcTemplate.queryForObject(countRows, Integer.class, accountId);
        assertThat(stored).isPositive();

        // Removing keeps the history (only YouTube's policy forces deletion).
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isNoContent());
        assertThat(jdbcTemplate.queryForObject(countRows, Integer.class, accountId)).isEqualTo(stored);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/summary").header("Authorization", bearer))
                .andExpect(jsonPath("$.total").value(0));

        // Adding it again restores the same record, so the stored history is shown again.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connected.connectionId())
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PROPERTY_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("RELINKED"))
                .andExpect(jsonPath("$.results[0].accountId").value(accountId.toString()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.status").value("ACTIVE"));
        assertThat(jdbcTemplate.queryForObject(countRows, Integer.class, accountId)).isEqualTo(stored);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_accounts WHERE external_account_id = ?",
                Integer.class, PROPERTY_ID)).isEqualTo(1);
    }

    @Test
    void discoveryNamesTheGoogleApiToEnableWhenTheAdminApiIsDisabled() throws Exception {
        Connected connected = connect();
        // Google's reply when the Analytics Admin API is not enabled in the OAuth client's Cloud project.
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/accountSummaries")).atPriority(1).willReturn(aResponse()
                .withStatus(403).withHeader("Content-Type", "application/json").withBody("""
                        {"error":{"code":403,"message":"Google Analytics Admin API has not been used in project 1234 before \
                        or it is disabled. Enable it by visiting https://console.developers.google.com/apis/api/\
                        analyticsadmin.googleapis.com/overview?project=1234 then retry.","status":"PERMISSION_DENIED",
                        "details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"SERVICE_DISABLED",
                        "domain":"googleapis.com","metadata":{"service":"analyticsadmin.googleapis.com"}}]}}""")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("platform-not-configured"))
                .andExpect(jsonPath("$.detail", containsString("analyticsadmin.googleapis.com")));
    }

    @Test
    void quotaExhaustionRequeuesAndDisconnectRevokes() throws Exception {
        Connected connected = connect();
        UUID accountId = addProperty(connected);
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA)).atPriority(1).willReturn(aResponse().withStatus(429)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":429,\"message\":\"Exhausted property tokens per hour\",\"status\":\"RESOURCE_EXHAUSTED\"}}")));
        syncWorker.runOnce();
        Map<String, Object> job = jdbcTemplate.queryForMap("""
                SELECT status, next_attempt_at > now() + interval '30 minutes' AS deferred FROM sync_jobs
                WHERE platform_account_id = ?""", accountId);
        assertThat(job.get("status")).isEqualTo("QUEUED");
        assertThat(job.get("deferred")).isEqualTo(true);

        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isNoContent());
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/revoke")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();
    }
}
