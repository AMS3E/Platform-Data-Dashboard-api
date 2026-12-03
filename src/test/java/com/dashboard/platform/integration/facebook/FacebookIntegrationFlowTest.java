package com.dashboard.platform.integration.facebook;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.integration.facebook.client.GraphApiClient;
import com.dashboard.platform.support.AbstractIntegrationTest;
import com.dashboard.platform.synchronization.scheduler.SyncWorker;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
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
 * End-to-end Facebook Pages flow against a WireMock stand-in for Facebook Login and the Graph API v27.0.
 * No real Meta app, Page or credential is used.
 */
class FacebookIntegrationFlowTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String APP_SECRET = "test-app-secret";
    static final String FB_USER_ID = "10000000001";
    static final String PAGE_ID = "111111111111111";
    static final String OTHER_PAGE_ID = "222222222222222";
    static final String REFUSED_PAGE_ID = "333333333333333";
    static final String USER_TOKEN = "EAA-long-lived-user";
    static final String PAGE_TOKEN = "EAA-page-token-111";
    static final ZoneId PT = ZoneId.of("America/Los_Angeles");
    static final DateTimeFormatter GRAPH_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ").withZone(ZoneOffset.UTC);
    static final String GRAPH = "/v27.0";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void platformUrls(DynamicPropertyRegistry registry) {
        registry.add("pdd.platforms.facebook.app-id", () -> "test-app-id");
        registry.add("pdd.platforms.facebook.app-secret", () -> APP_SECRET);
        registry.add("pdd.platforms.facebook.dialog-base-url", WIREMOCK::baseUrl);
        registry.add("pdd.platforms.facebook.graph-base-url", WIREMOCK::baseUrl);
    }

    @Autowired
    SyncWorker syncWorker;

    @Autowired
    com.dashboard.platform.integration.facebook.client.GraphUsageGuard usageGuard;

    LocalDate yesterday;
    long tokenExpiresAt;
    long dataAccessExpiresAt;

    @BeforeEach
    void stubGraph() {
        WIREMOCK.resetAll();
        usageGuard.reset();
        yesterday = LocalDate.now(PT).minusDays(1);
        tokenExpiresAt = Instant.now().plus(Duration.ofDays(60)).getEpochSecond();
        dataAccessExpiresAt = Instant.now().plus(Duration.ofDays(90)).getEpochSecond();
        // Token inspection with the app access token (app-id|app-secret) in the Authorization header.
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).withQueryParam("input_token", equalTo(USER_TOKEN))
                .withHeader("Authorization", equalTo("Bearer test-app-id|" + APP_SECRET))
                .willReturn(graphJson("""
                        {"data":{"app_id":"test-app-id","type":"USER","application":"Dashboard","user_id":"%s",
                         "is_valid":true,"expires_at":%d,"data_access_expires_at":%d,
                         "scopes":["pages_show_list","pages_read_engagement","read_insights","public_profile"]}}"""
                        .formatted(FB_USER_ID, tokenExpiresAt, dataAccessExpiresAt))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token")).withQueryParam("code", equalTo("fb-auth-code"))
                .willReturn(graphJson("{\"access_token\":\"EAA-short-lived\",\"token_type\":\"bearer\",\"expires_in\":3600}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token"))
                .withQueryParam("grant_type", equalTo("fb_exchange_token"))
                .withQueryParam("fb_exchange_token", equalTo("EAA-short-lived"))
                .willReturn(graphJson("{\"access_token\":\"" + USER_TOKEN + "\",\"token_type\":\"bearer\",\"expires_in\":5183944}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me")).willReturn(graphJson("""
                {"id":"%s","name":"Page Owner"}""".formatted(FB_USER_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/permissions")).willReturn(graphJson("""
                {"data":[{"permission":"pages_show_list","status":"granted"},
                         {"permission":"pages_read_engagement","status":"granted"},
                         {"permission":"read_insights","status":"granted"},
                         {"permission":"public_profile","status":"granted"}]}""")));
        WIREMOCK.stubFor(WireMock.delete(urlPathEqualTo(GRAPH + "/me/permissions")).willReturn(graphJson("{\"success\":true}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).willReturn(graphJson("""
                {"data":[
                  {"id":"%s","name":"Analyzed Page","username":"analyzedpage","picture":{"data":{"url":"https://img.example/p.jpg"}},
                   "tasks":["ANALYZE","ADVERTISE","CREATE_CONTENT","MODERATE"]},
                  {"id":"%s","name":"Moderated Page","tasks":["MODERATE"]}],
                 "paging":{"cursors":{"before":"x","after":"y"}}}""".formatted(PAGE_ID, OTHER_PAGE_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).withQueryParam("fields", equalTo("id,access_token"))
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN))
                .willReturn(graphJson("{\"id\":\"%s\",\"access_token\":\"%s\"}".formatted(PAGE_ID, PAGE_TOKEN))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID))
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count"))
                .willReturn(graphJson("{\"id\":\"%s\",\"name\":\"Analyzed Page\",\"followers_count\":5400,\"fan_count\":5100}"
                        .formatted(PAGE_ID))));
        String insights = insightsJson(
                "page_media_view", "page_total_media_view_unique", "page_post_engagements", "page_views_total",
                "page_video_views", "page_daily_follows_unique", "page_daily_unfollows_unique", "page_total_actions",
                "page_video_view_time");
        String reactions = ",{\"name\":\"page_actions_post_reactions_total\",\"period\":\"day\",\"values\":["
                + value("{\"like\":8,\"love\":2}", yesterday.minusDays(1)) + ","
                + value("{\"like\":10,\"wow\":1,\"haha\":1}", yesterday) + "]}";
        // page_follows: the follower count at the end of each day.
        String follows = ",{\"name\":\"page_follows\",\"period\":\"day\",\"values\":["
                + value(5390, yesterday.minusDays(2)) + "," + value(5395, yesterday.minusDays(1)) + ","
                + value(5398, yesterday) + "]}";
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).willReturn(graphJson(
                insights.substring(0, insights.length() - 2) + reactions + follows + "]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/posts")).willReturn(graphJson("""
                {"data":[
                  {"id":"%1$s_1","message":"Hello followers","created_time":"2026-10-01T10:00:00+0000",
                   "permalink_url":"https://www.facebook.com/%1$s/posts/1","full_picture":"https://img.example/1.jpg",
                   "insights":{"data":[
                     {"name":"post_media_view","period":"lifetime","values":[{"value":900}]},
                     {"name":"post_total_media_view_unique","period":"lifetime","values":[{"value":700}]},
                     {"name":"post_clicks","period":"lifetime","values":[{"value":33}]},
                     {"name":"post_reactions_by_type_total","period":"lifetime","values":[{"value":{"like":20,"love":5}}]}]},
                   "comments":{"data":[],"summary":{"order":"ranked","total_count":12,"can_comment":true}},
                   "shares":{"count":4}},
                  {"id":"%1$s_2","created_time":"2026-10-10T10:00:00+0000",
                   "permalink_url":"https://www.facebook.com/%1$s/posts/2",
                   "insights":{"data":[{"name":"post_media_view","period":"lifetime","values":[{"value":400}]}]}}],
                 "paging":{"cursors":{"before":"a","after":"b"}}}""".formatted(PAGE_ID))));
    }

    /**
     * A Graph JSON answer with Graph's real content type: most Graph responses say text/javascript, not
     * application/json (the dashboard must read them anyway).
     */
    static ResponseDefinitionBuilder graphJson(String body) {
        return aResponse().withStatus(200).withHeader("Content-Type", "text/javascript; charset=UTF-8").withBody(body);
    }

    /** A Graph error as Graph sends it (text/javascript, an {@code error} object with the code). */
    static ResponseDefinitionBuilder graphError(int status, int code, String message) {
        return aResponse().withStatus(status).withHeader("Content-Type", "text/javascript; charset=UTF-8")
                .withBody("{\"error\":{\"message\":\"%s\",\"type\":\"OAuthException\",\"code\":%d}}".formatted(message, code));
    }

    /** Three daily values per metric (100/120/140 + offset) for the last three complete days in Pacific Time. */
    String insightsJson(String... metrics) {
        StringBuilder json = new StringBuilder("{\"data\":[");
        for (int m = 0; m < metrics.length; m++) {
            int base = 100 + m * 1000;
            json.append(m == 0 ? "" : ",").append("{\"name\":\"").append(metrics[m]).append("\",\"period\":\"day\",\"values\":[")
                    .append(value(base, yesterday.minusDays(2))).append(',')
                    .append(value(base + 20, yesterday.minusDays(1))).append(',')
                    .append(value(base + 40, yesterday)).append("]}");
        }
        return json.append("]}").toString();
    }

    /** Graph reports a day's value with end_time = the following midnight Pacific Time, in UTC. */
    static String value(int value, LocalDate day) {
        return value(String.valueOf(value), day);
    }

    static String value(String value, LocalDate day) {
        return "{\"value\":" + value + ",\"end_time\":\"" + GRAPH_TIME.format(day.plusDays(1).atStartOfDay(PT)) + "\"}";
    }

    record Connected(Session session, UUID connectionId) {
    }

    record Started(String state, Cookie binding) {
    }

    Started start(Session session) throws Exception {
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("/v27.0/dialog/oauth")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("read_insights")))
                .andExpect(jsonPath("$.authorizationUrl", containsString(
                        "redirect_uri=http://localhost:3000/api/integrations/facebook/callback")))
                .andExpect(jsonPath("$.authorizationUrl", not(containsString("code_challenge"))))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        return new Started(state, start.getResponse().getCookie("pdd_oauth_binding"));
    }

    /** Completes the login dialog with an authorization code; returns the redirect location. */
    String callback(Started started) throws Exception {
        return callback(started, "fb-auth-code");
    }

    String callback(Started started, String code) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/callback")
                        .param("state", started.state()).param("code", code).cookie(started.binding()))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
    }

    /** Reconnect flow for an existing connection: returns the state and binding cookie. */
    Started startReconnect(Session session, UUID connectionId) throws Exception {
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect", connectionId)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("auth_type=rerequest")))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        return new Started(UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state"),
                start.getResponse().getCookie("pdd_oauth_binding"));
    }

    static final String FB_USER_2 = "20000000002";
    static final String USER_TOKEN_2 = "EAA-long-lived-user-2";
    static final String PAGE_TOKEN_2 = "EAA-page-token-111-via-2";

    /** A second Facebook account ("Co-admin", code fb-auth-code-2) that also manages PAGE_ID with the Analyze task. */
    void stubSecondFacebookAccount() {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token")).atPriority(1)
                .withQueryParam("code", equalTo("fb-auth-code-2"))
                .willReturn(graphJson("{\"access_token\":\"EAA-short-lived-2\",\"token_type\":\"bearer\",\"expires_in\":3600}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/oauth/access_token")).atPriority(1)
                .withQueryParam("fb_exchange_token", equalTo("EAA-short-lived-2"))
                .willReturn(graphJson("{\"access_token\":\"" + USER_TOKEN_2 + "\",\"token_type\":\"bearer\",\"expires_in\":5183944}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN_2))
                .willReturn(graphJson("{\"id\":\"" + FB_USER_2 + "\",\"name\":\"Co-admin\"}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1)
                .withQueryParam("input_token", equalTo(USER_TOKEN_2))
                .willReturn(graphJson("""
                        {"data":{"app_id":"test-app-id","user_id":"%s","is_valid":true,"expires_at":0,
                         "data_access_expires_at":%d}}""".formatted(FB_USER_2, dataAccessExpiresAt))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN_2))
                .willReturn(graphJson("{\"data\":[{\"id\":\"" + PAGE_ID + "\",\"name\":\"Analyzed Page\",\"tasks\":[\"ANALYZE\"],"
                        + "\"followers_count\":5400,\"fan_count\":5100}]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,access_token"))
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN_2))
                .willReturn(graphJson("{\"id\":\"" + PAGE_ID + "\",\"access_token\":\"" + PAGE_TOKEN_2 + "\"}")));
    }

    Map<String, Object> pageAccount(UUID accountId) {
        return jdbcTemplate.queryForMap("SELECT connection_id, status, status_reason FROM platform_accounts WHERE id = ?",
                accountId);
    }

    static UUID connectionIdFrom(String location) {
        return UUID.fromString(location.replaceAll(".*/connections/([^/]+)/select.*", "$1"));
    }

    Connected connect() throws Exception {
        Session session = registerAndLogin();
        String location = callback(start(session));
        assertThat(location).startsWith("http://localhost:3000/platforms/connections/").endsWith("/select?result=connected");
        return new Connected(session, connectionIdFrom(location));
    }

    UUID addPage(Connected connected) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + PAGE_ID + "')].eligible", hasItem(true)))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + OTHER_PAGE_ID + "')].eligible", hasItem(false)))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + OTHER_PAGE_ID + "')].ineligibleReason",
                        hasItem(containsString("Analyze"))));
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PAGE_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andReturn();
        return UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));
    }

    @Test
    void connectSelectSyncAndReadPageAnalytics() throws Exception {
        Connected connected = connect();
        String bearer = connected.session().bearer();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].platform").value("FACEBOOK"))
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].externalUserName").value("Page Owner"))
                .andExpect(jsonPath("$.items[0].missingScopes").isEmpty())
                // The sign-in ends when Meta's data access expires, not when the 60-day user token does.
                .andExpect(jsonPath("$.items[0].authorizationExpiresAt")
                        .value(Instant.ofEpochSecond(dataAccessExpiresAt).toString()));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT access_token_expires_at FROM oauth_credentials WHERE kind = 'USER'", java.sql.Timestamp.class)
                .toInstant()).isEqualTo(Instant.ofEpochSecond(tokenExpiresAt));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/debug_token"))
                .withQueryParam("input_token", equalTo(USER_TOKEN)));

        UUID accountId = addPage(connected);
        // The Page token is stored as a separate, encrypted Page credential.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials WHERE kind = 'PAGE'", Integer.class))
                .isEqualTo(1);
        List<byte[]> stored = jdbcTemplate.queryForList("SELECT access_token_enc FROM oauth_credentials", byte[].class);
        assertThat(stored).allSatisfy(bytes -> assertThat(new String(bytes, StandardCharsets.ISO_8859_1))
                .doesNotContain("EAA-"));

        assertThat(syncWorker.runOnce()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");

        // Collection uses the Page token with appsecret_proof; the token travels only in the Authorization header.
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                .withHeader("Authorization", equalTo("Bearer " + PAGE_TOKEN))
                .withQueryParam("appsecret_proof", equalTo(GraphApiClient.hmacSha256Hex(APP_SECRET, PAGE_TOKEN)))
                .withQueryParam("period", equalTo("day")));
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))))
                .allSatisfy(r -> assertThat(r.getUrl()).doesNotContain("access_token"));
        List<String> endpoints = jdbcTemplate.queryForList("SELECT endpoint FROM sync_logs WHERE endpoint IS NOT NULL", String.class);
        assertThat(endpoints).isNotEmpty().allSatisfy(e -> assertThat(e).doesNotContain("EAA").doesNotContain("appsecret"));

        // Daily values are stored once per Pacific day even though every 89-day chunk returned the same rows.
        Integer viewRows = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ?""", Integer.class, accountId);
        assertThat(viewRows).isEqualTo(3);
        Map<String, Object> newest = jdbcTemplate.queryForMap("""
                SELECT m.period_start, m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ? ORDER BY m.period_start DESC LIMIT 1""", accountId);
        assertThat(newest.get("period_start").toString()).isEqualTo(yesterday.toString());
        assertThat(((java.math.BigDecimal) newest.get("value")).intValue()).isEqualTo(140);

        String from = yesterday.minusDays(6).toString();
        String to = yesterday.toString();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to).param("metrics", "facebook.views").param("granularity", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].points.length()").value(7))
                .andExpect(jsonPath("$.items[0].points[6].value").value(140));

        // Views are additive; Viewers are unique counts, so no range total is invented for them.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD")
                        .param("metrics", "facebook.views,facebook.viewers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.metricCode=='facebook.views')].current.value", hasItem(360.0)))
                .andExpect(jsonPath("$.items[?(@.metricCode=='facebook.viewers')].current.flags[*]",
                        hasItem("NOT_AVAILABLE_FOR_RANGE")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='" + PAGE_ID + "_1')].metrics['facebook.post.reactions'].value",
                        hasItem(25.0)))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='" + PAGE_ID + "_1')].contentType", hasItem("POST")))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='" + PAGE_ID + "_1')].metrics['facebook.post.comments'].value",
                        hasItem(12.0)))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='" + PAGE_ID + "_1')].metrics['facebook.post.shares'].value",
                        hasItem(4.0)))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='" + PAGE_ID + "_2')].metrics['facebook.post.shares'].value",
                        hasItem(0.0)));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to).param("metrics", "facebook.reactions").param("granularity", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].points[5].value").value(10))
                .andExpect(jsonPath("$.items[0].points[6].value").value(12));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/posts"))
                .withQueryParam("fields", containing("comments.summary(true).limit(0),shares")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("FACEBOOK"))
                .andExpect(jsonPath("$.platforms[0].accountCount").value(1));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.followers')].available", hasItem(true)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.cta_clicks')].available", hasItem(true)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.reactions_by_type')].state",
                        hasItem("AVAILABLE")));

        // Call-to-action clicks as reported; video view time from Meta's milliseconds to seconds.
        assertThat(newestDaily(accountId, "facebook.cta_clicks")).isEqualByComparingTo("7140");
        assertThat(newestDaily(accountId, "facebook.video_view_time")).isEqualByComparingTo("8.14");
        // Reactions by type come from the same response as the reactions total, one row per type and day.
        List<Map<String, Object>> byType = jdbcTemplate.queryForList("""
                SELECT m.period_start, m.dimension_key, m.dimension_value, m.value FROM account_metrics m
                JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.reactions_by_type' AND m.platform_account_id = ?
                ORDER BY m.period_start, m.dimension_value""", accountId);
        assertThat(byType).extracting(r -> r.get("dimension_value")).containsExactly("like", "love", "haha", "like", "wow");
        assertThat(byType).allSatisfy(r -> assertThat(r.get("dimension_key")).isEqualTo("reaction_type"));
        assertThat(((java.math.BigDecimal) byType.get(3).get("value")).intValue()).isEqualTo(10);
        // Followers: the end-of-day counts of past days from Page Insights, today's from the Page's followers_count.
        List<Map<String, Object>> followers = jdbcTemplate.queryForList("""
                SELECT m.period_start, m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.followers' AND m.platform_account_id = ? AND m.period_type = 'INSTANT'
                ORDER BY m.period_start""", accountId);
        assertThat(followers).extracting(r -> ((java.math.BigDecimal) r.get("value")).intValue())
                .containsExactly(5390, 5395, 5398, 5400);
        assertThat(followers.getLast().get("period_start").toString()).isEqualTo(LocalDate.now(PT).toString());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/metric-definitions").header("Authorization", bearer)
                        .param("platform", "FACEBOOK"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.code=='facebook.video_view_time')].unit", hasItem("SECONDS")))
                .andExpect(jsonPath("$.items[?(@.code=='facebook.reactions_by_type')].displayName",
                        hasItem("Reactions by type")))
                .andExpect(jsonPath("$.items[?(@.code=='facebook.cta_clicks')].displayName",
                        hasItem("Call-to-action clicks")));
    }

    java.math.BigDecimal newestDaily(UUID accountId, String code) {
        return jdbcTemplate.queryForObject("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = ? AND m.platform_account_id = ? AND m.period_type = 'DAY' AND m.dimension_key = ''
                ORDER BY m.period_start DESC LIMIT 1""", java.math.BigDecimal.class, code, accountId);
    }

    @Test
    void metaUsageNearItsLimitPausesThePageUntilMetasEstimateAndKeepsWhatWasRead() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .willReturn(graphJson("{\"data\":[]}").withHeader("X-Business-Use-Case-Usage",
                        "{\"" + PAGE_ID + "\":[{\"type\":\"pages\",\"call_count\":95,\"total_cputime\":20,"
                                + "\"total_time\":30,\"estimated_time_to_regain_access\":12}]}")));
        Connected connected = connect();
        UUID accountId = addPage(connected);
        Instant before = Instant.now();
        syncWorker.runOnce();

        // The first 89-day chunk reported 95 % usage: no further insights request, the job waits for Meta's estimate.
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")))).hasSize(1);
        Map<String, Object> job = jdbcTemplate.queryForMap(
                "SELECT id, status, next_attempt_at FROM sync_jobs WHERE platform_account_id = ?", accountId);
        assertThat(job.get("status")).isEqualTo("QUEUED");
        Instant next = ((java.sql.Timestamp) job.get("next_attempt_at")).toInstant();
        assertThat(next).isBetween(before.plus(Duration.ofMinutes(11)), Instant.now().plus(Duration.ofMinutes(12)));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT message FROM sync_logs WHERE sync_job_id = ? AND event = 'RATE_LIMITED'", String.class, job.get("id")))
                .contains("resume at");
        // The follower and like counts read before the pause are kept.
        assertThat(newestCount(accountId, "facebook.followers")).isEqualByComparingTo("5400");
        // The account's sync status says why the job waits and until when.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.activeJob.status").value("QUEUED"))
                .andExpect(jsonPath("$.syncStatus.activeJob.waitingFor").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.syncStatus.activeJob.nextAttemptAt").isNotEmpty());
    }

    java.math.BigDecimal newestCount(UUID accountId, String code) {
        return jdbcTemplate.queryForObject("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = ? AND m.platform_account_id = ? AND m.period_type = 'INSTANT'
                ORDER BY m.period_start DESC LIMIT 1""", java.math.BigDecimal.class, code, accountId);
    }

    @Test
    void aTransientGraphErrorIsRetriedOnceInPlace() throws Exception {
        String transientError = "{\"error\":{\"message\":\"An unexpected error has occurred.\","
                + "\"type\":\"OAuthException\",\"code\":2,\"is_transient\":true}}";
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count"))
                .inScenario("transient").whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json").withBody(transientError))
                .willSetStateTo("recovered"));
        Connected connected = connect();
        UUID accountId = addPage(connected);
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID))
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count")));
    }

    static final String SYSTEM_TOKEN = "EAA-system-user-token";
    static final String SYSTEM_USER_ID = "40000000004";

    /** A Business system user ("Dashboard") with PAGE_ID assigned, as Business Settings creates it. */
    void stubSystemUser(String type, String appId, boolean valid, String scopes) {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1)
                .withQueryParam("input_token", equalTo(SYSTEM_TOKEN))
                .willReturn(graphJson("""
                        {"data":{"app_id":"%s","type":"%s","user_id":"%s","is_valid":%s,"expires_at":0,
                         "data_access_expires_at":0,"scopes":[%s]}}""".formatted(appId, type, SYSTEM_USER_ID, valid, scopes))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me")).atPriority(1).withHeader("Authorization", equalTo("Bearer " + SYSTEM_TOKEN))
                .willReturn(graphJson("{\"id\":\"" + SYSTEM_USER_ID + "\",\"name\":\"Dashboard\"}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer " + SYSTEM_TOKEN))
                .willReturn(graphJson("{\"data\":[{\"id\":\"%s\",\"name\":\"Analyzed Page\",\"tasks\":[\"ANALYZE\"]}]}"
                        .formatted(PAGE_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1).withQueryParam("fields", equalTo("id,access_token"))
                .withHeader("Authorization", equalTo("Bearer " + SYSTEM_TOKEN))
                .willReturn(graphJson("{\"id\":\"%s\",\"access_token\":\"EAA-page-token-system\"}".formatted(PAGE_ID))));
    }

    static final String ALL_THREE = "\"pages_show_list\",\"pages_read_engagement\",\"read_insights\"";

    MvcResult connectSystemUser(Session session, int expectedStatus) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/integrations/facebook/token")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessToken\":\" " + SYSTEM_TOKEN + " \"}"))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    @Test
    void aSystemUserKeepsAPageThatALaterPersonalSignInNoLongerShares() throws Exception {
        // The person adds the Page, then signs in again sharing only another Page: Facebook takes the first one away.
        Connected personal = connect();
        UUID accountId = addPage(personal);
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1).withHeader("Authorization", equalTo("Bearer " + USER_TOKEN))
                .willReturn(graphJson("{\"data\":[{\"id\":\"%s\",\"name\":\"Moderated Page\",\"tasks\":[\"MODERATE\"]}]}"
                        .formatted(OTHER_PAGE_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1).withQueryParam("fields", equalTo("id,access_token"))
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN))
                .willReturn(graphError(400, 100, "(#100) Object does not exist, cannot be loaded due to missing permission")));
        callback(startReconnect(personal.session(), personal.connectionId()));
        assertThat(pageAccount(accountId).get("status")).isEqualTo("PERMISSION_MISSING");

        // A Business system user with the Page assigned is connected with its token.
        stubSystemUser("SYSTEM_USER", "test-app-id", true, ALL_THREE);
        MvcResult connected = connectSystemUser(personal.session(), 201);
        String body = connected.getResponse().getContentAsString();
        assertThat(body).contains("Dashboard (system user)").doesNotContain(SYSTEM_TOKEN);
        UUID systemConnection = UUID.fromString(JsonPath.read(body, "$.connectionId"));

        // The Page moves to the system user and works again, with a Page token derived from the system user's token.
        Map<String, Object> page = pageAccount(accountId);
        assertThat(page.get("status")).isEqualTo("ACTIVE");
        assertThat(page.get("connection_id")).isEqualTo(systemConnection);
        jdbcTemplate.update("DELETE FROM sync_jobs WHERE status <> 'QUEUED'");
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                .withHeader("Authorization", equalTo("Bearer EAA-page-token-system")));

        // Another personal sign-in that shares only a different Page no longer takes it away.
        callback(startReconnect(personal.session(), personal.connectionId()));
        assertThat(pageAccount(accountId).get("status")).isEqualTo("ACTIVE");
        assertThat(pageAccount(accountId).get("connection_id")).isEqualTo(systemConnection);

        // The token is stored encrypted only, and never written to the audit log.
        assertThat(jdbcTemplate.queryForList("SELECT access_token_enc FROM oauth_credentials", byte[].class))
                .allSatisfy(bytes -> assertThat(new String(bytes, StandardCharsets.ISO_8859_1)).doesNotContain("EAA-"));
        assertThat(jdbcTemplate.queryForList("SELECT details::text FROM audit_logs", String.class))
                .noneSatisfy(d -> assertThat(d).contains(SYSTEM_TOKEN));

        // Disconnecting the system user removes it from the dashboard but never revokes it in the business portfolio.
        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", systemConnection)
                        .header("Authorization", personal.session().bearer()))
                .andExpect(status().is2xxSuccessful());
        WIREMOCK.verify(0, deleteRequestedFor(urlPathEqualTo(GRAPH + "/me/permissions")));
    }

    @Test
    void aProvidedTokenThatCannotBeUsedIsRefusedWithWhatToChange() throws Exception {
        Session session = registerAndLogin();
        String[][] cases = {
                {"SYSTEM_USER", "another-app", "true", ALL_THREE, "generated for another Meta app"},
                {"SYSTEM_USER", "test-app-id", "false", ALL_THREE, "not valid any more"},
                {"USER", "test-app-id", "true", ALL_THREE, "not a Business system user token"},
                {"SYSTEM_USER", "test-app-id", "true", "\"pages_show_list\",\"pages_read_engagement\"", "lacks read_insights"},
        };
        for (String[] c : cases) {
            stubSystemUser(c[0], c[1], Boolean.parseBoolean(c[2]), c[3]);
            String body = connectSystemUser(session, 422).getResponse().getContentAsString();
            assertThat(body).contains("provided-token-rejected").contains(c[4]).doesNotContain(SYSTEM_TOKEN);
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections WHERE owner_user_id = ?",
                Integer.class, session.userId())).isZero();
        // An empty token is a validation error.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/integrations/facebook/token")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessToken\":\"  \"}"))
                .andExpect(status().isBadRequest());
        // Platforms without tokens of their own refuse the request.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/integrations/youtube/token")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessToken\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void refusedCommentCountsNeverMarkThePagesOrTheSignInAsMissingAPermission() throws Exception {
        // Seen on 2026-11-26 with a newer Meta app: /posts with comments.summary answered code 10 ("requires the
        // pages_read_user_content permission"); the same request without comments worked. Before, that one refusal
        // marked every Page and the sign-in "permission missing" until a reconnect.
        String postsPath = GRAPH + "/" + PAGE_ID + "/posts";
        WIREMOCK.stubFor(get(urlPathEqualTo(postsPath)).atPriority(1).withQueryParam("fields", containing("comments.summary"))
                .willReturn(graphError(400, 10, "(#10) This endpoint requires the 'pages_read_user_content' permission "
                        + "or the 'Page Public Content Access' feature.")));
        WIREMOCK.stubFor(get(urlPathEqualTo(postsPath)).atPriority(2).willReturn(graphJson("""
                {"data":[{"id":"%1$s_9","message":"Hello","created_time":"2026-10-01T10:00:00+0000",
                  "permalink_url":"https://www.facebook.com/%1$s/posts/9",
                  "insights":{"data":[{"name":"post_media_view","period":"lifetime","values":[{"value":321}]}]},
                  "shares":{"count":2}}],
                 "paging":{"cursors":{"before":"a","after":"b"}}}""".formatted(PAGE_ID))));

        Connected connected = connect();
        UUID accountId = addPage(connected);
        assertThat(syncWorker.runOnce()).isEqualTo(1);

        // The job finishes with a warning; the Page and the sign-in stay usable, no reconnect needed.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isIn("SUCCEEDED", "PARTIAL");
        assertThat(pageAccount(accountId).get("status")).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connected.connectionId())).isEqualTo("ACTIVE");
        // Daily analytics and the posts (with their insights) are stored; comment counts are left out, not set to 0.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM content_items WHERE platform_account_id = ?",
                Integer.class, accountId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM content_metrics cm JOIN metric_definitions d ON d.id = cm.metric_definition_id
                JOIN content_items ci ON ci.id = cm.content_item_id
                WHERE d.code = 'facebook.post.comments' AND ci.platform_account_id = ?""", Integer.class, accountId)).isZero();
        assertThat(jdbcTemplate.queryForList("SELECT message FROM sync_logs WHERE message IS NOT NULL", String.class))
                .anySatisfy(m -> assertThat(m).contains("comment counts").contains("pages_read_user_content"));
    }

    @Test
    void oneMetricThatKeepsFailingTemporarilyNoLongerFailsTheWholeSync() throws Exception {
        // Seen on 2026-11-26 for a real Page: page_follows always answered code 2 (HTTP 500), and every request that
        // asked for it together with the other metrics failed the same way, so the Page never synced.
        String insightsPath = GRAPH + "/" + PAGE_ID + "/insights";
        WIREMOCK.stubFor(get(urlPathEqualTo(insightsPath)).atPriority(1).withQueryParam("metric", matching(".*,.*page_follows.*"))
                .willReturn(graphError(500, 2, "An unexpected error has occurred. Please retry your request later.")));
        WIREMOCK.stubFor(get(urlPathEqualTo(insightsPath)).atPriority(1).withQueryParam("metric", equalTo("page_follows"))
                .willReturn(graphError(500, 2, "An unexpected error has occurred. Please retry your request later.")));
        // Without page_follows, the other metrics are answered (together or alone).
        WIREMOCK.stubFor(get(urlPathEqualTo(insightsPath)).atPriority(2).withQueryParam("metric", matching(".*,.*"))
                .willReturn(graphJson(insightsJson("page_media_view"))));
        WIREMOCK.stubFor(get(urlPathEqualTo(insightsPath)).atPriority(2).withQueryParam("metric", equalTo("page_media_view"))
                .willReturn(graphJson(insightsJson("page_media_view"))));
        WIREMOCK.stubFor(get(urlPathEqualTo(insightsPath)).atPriority(3).willReturn(graphJson("{\"data\":[]}")));

        Connected connected = connect();
        UUID accountId = addPage(connected);
        assertThat(syncWorker.runOnce()).isEqualTo(1);

        // The job finishes (PARTIAL: finished with a warning, one metric skipped) instead of failing.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("PARTIAL");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(3);
        // No follower history was invented for the failing metric.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.followers' AND m.platform_account_id = ? AND m.period_start < ?""", Integer.class,
                accountId, LocalDate.now(PT))).isZero();
        // page_follows is not marked as retired: it is asked again at the next sync.
        assertThat(pageAccount(accountId).get("status")).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForList("SELECT message FROM sync_logs WHERE message IS NOT NULL", String.class))
                .anySatisfy(m -> assertThat(m).contains("temporary error for page_follows"));
    }

    @Test
    void followerCountriesAreShownWhenMetaReturnsThemAndNothingIsGuessedOtherwise() throws Exception {
        String invalidMetric = "{\"error\":{\"message\":\"(#100) The value must be a valid insights metric\","
                + "\"type\":\"OAuthException\",\"code\":100}}";
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .withQueryParam("metric", equalTo("page_follows_country"))
                .willReturn(graphJson("{\"data\":[{\"name\":\"page_follows_country\",\"period\":\"day\",\"values\":["
                        + value("{\"KH\":1200,\"US\":80}", yesterday.minusDays(1)) + ","
                        + value("{\"KH\":1210,\"TH\":15,\"US\":81}", yesterday) + "]}]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .withQueryParam("metric", equalTo("page_follows_city"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json").withBody(invalidMetric)));
        Connected connected = connect();
        UUID accountId = addPage(connected);
        String bearer = connected.session().bearer();

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId).header("Authorization", bearer)
                        .param("from", yesterday.minusDays(6).toString()).param("to", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.breakdowns.length()").value(1))
                .andExpect(jsonPath("$.breakdowns[0].key").value("country"))
                .andExpect(jsonPath("$.breakdowns[0].metricLabel").value("Followers"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].key").value("KH"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].label").value("Cambodia"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].value").value(1210))
                .andExpect(jsonPath("$.breakdowns[0].rows[2].key").value("TH"));

        // Meta returns no breakdown (a plain number, or the metric is rejected): the page says why, nothing is estimated.
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .withQueryParam("metric", equalTo("page_follows_country"))
                .willReturn(graphJson("{\"data\":[{\"name\":\"page_follows_country\",\"period\":\"day\",\"values\":["
                        + value(0, yesterday) + "]}]}")));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId).header("Authorization", bearer)
                        .param("from", yesterday.minusDays(13).toString()).param("to", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.unavailableReason", containsString("Facebook did not return follower countries")));
    }

    @Test
    void aSmallPageWithoutInsightsIsExplainedAndNothingIsGuessed() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count"))
                .willReturn(graphJson("{\"id\":\"%s\",\"name\":\"Analyzed Page\",\"followers_count\":45,\"fan_count\":42}"
                        .formatted(PAGE_ID))));
        var noInsights = WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .willReturn(graphJson("{\"data\":[]}")));
        Connected connected = connect();
        UUID accountId = addPage(connected);
        String bearer = connected.session().bearer();
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.views')].available", hasItem(false)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.views')].state", hasItem("UNSUPPORTED")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.views')].reason",
                        hasItem(containsString("at least 100 likes; this Page has 42"))))
                // Counts are read from Page fields, not insights: still available.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.followers')].available", hasItem(true)));

        // Once Meta returns insights for the Page, they are available again whatever its like count.
        WIREMOCK.removeStub(noInsights);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().is2xxSuccessful());
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.views')].available", hasItem(true)));
    }

    @Test
    void anotherUserCannotSeeOrChangeSomeoneElsesFacebookSignInOrPage() throws Exception {
        Connected owner = connect();
        UUID accountId = addPage(owner);
        UUID connectionId = owner.connectionId();
        String other = registerAndLogin().bearer();

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}", connectionId).header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connectionId)
                        .header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connectionId)
                        .header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PAGE_ID + "\"]}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect", connectionId)
                        .header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/sync", connectionId)
                        .header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", connectionId)
                        .header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", other))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", other)
                        .param("from", yesterday.minusDays(6).toString()).param("to", yesterday.toString())
                        .param("metrics", "facebook.views"))
                .andExpect(status().isNotFound());

        // The owner's sign-in and Page are untouched.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connectionId)).isEqualTo("ACTIVE");
        assertThat(pageAccount(accountId).get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void twoFacebookAccountsShareAPageWithoutDuplicatesAndDisconnectMovesItToTheOther() throws Exception {
        stubSecondFacebookAccount();
        Connected first = connect();
        UUID accountId = addPage(first);
        Session session = first.session();

        String location = callback(start(session), "fb-auth-code-2");
        assertThat(location).endsWith("/select?result=connected");
        UUID second = connectionIdFrom(location);
        assertThat(second).isNotEqualTo(first.connectionId());
        // Signing in again with the same Facebook account updates its connection instead of adding one.
        assertThat(callback(start(session), "fb-auth-code-2")).contains("/connections/" + second + "/select");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM platform_connections WHERE status <> 'DISCONNECTED'", Integer.class)).isEqualTo(2);

        // The second account lists the same Page: it stays one account, linked to the first sign-in.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", second)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].accountId").value(accountId.toString()))
                .andExpect(jsonPath("$.items[0].alreadyAdded").value(false))
                .andExpect(jsonPath("$.items[0].statistics[?(@.code=='followers')].value", hasItem(5400)));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_accounts WHERE removed_at IS NULL",
                Integer.class)).isEqualTo(1);
        assertThat(pageAccount(accountId).get("connection_id")).isEqualTo(first.connectionId());

        // Reconnecting the first sign-in with the other Facebook account is refused.
        assertThat(callback(startReconnect(session, first.connectionId()), "fb-auth-code-2"))
                .contains("oauthError=reconnect-identity-mismatch");

        // Disconnecting the first sign-in moves the Page to the second, with the second sign-in's Page token.
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", first.connectionId())
                        .header("Authorization", session.bearer()))
                .andExpect(status().isNoContent());
        Map<String, Object> moved = pageAccount(accountId);
        assertThat(moved.get("connection_id")).isEqualTo(second);
        assertThat(moved.get("status")).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM oauth_credentials WHERE kind = 'PAGE' AND platform_account_id = ? AND connection_id = ?""",
                Integer.class, accountId, second)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details FROM audit_logs WHERE action = 'ACCOUNT_RELINKED'", String.class))
                .contains("\"trigger\":\"disconnect\"").contains(first.connectionId().toString());
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                .withHeader("Authorization", equalTo("Bearer " + PAGE_TOKEN_2)));

        // Without another sign-in that manages it, the Page waits for a reconnect.
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", second)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isNoContent());
        assertThat(pageAccount(accountId).get("status")).isEqualTo("NEEDS_REAUTH");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();

        // Signing in again (a new connection) brings the stranded Page back without selecting it again.
        String again = callback(start(session), "fb-auth-code-2");
        Map<String, Object> restored = pageAccount(accountId);
        assertThat(restored.get("connection_id")).isEqualTo(connectionIdFrom(again));
        assertThat(restored.get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void reconnectRenewsPageTokensRestoresPagesAndReportsPagesNoLongerShared() throws Exception {
        Connected connected = connect();
        UUID accountId = addPage(connected);
        Session session = connected.session();
        // Facebook rejected the Page token (for example after a password change): the Page waits for a reconnect.
        jdbcTemplate.update("UPDATE platform_accounts SET status = 'NEEDS_REAUTH', status_reason = 'expired' WHERE id = ?",
                accountId);
        jdbcTemplate.update("UPDATE platform_connections SET status = 'EXPIRED' WHERE id = ?", connected.connectionId());
        jdbcTemplate.update("DELETE FROM sync_jobs");
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1).withQueryParam("fields", equalTo("id,access_token"))
                .willReturn(graphJson("{\"id\":\"%s\",\"access_token\":\"EAA-page-token-renewed\"}".formatted(PAGE_ID))));

        assertThat(callback(startReconnect(session, connected.connectionId())))
                .contains("/connections/" + connected.connectionId() + "/select?result=connected");
        Map<String, Object> restored = pageAccount(accountId);
        assertThat(restored.get("status")).isEqualTo("ACTIVE");
        assertThat(restored.get("status_reason")).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials WHERE kind = 'PAGE'", Integer.class))
                .isEqualTo(1);
        // The restored Page is synchronised again, with the renewed Page token.
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                .withHeader("Authorization", equalTo("Bearer EAA-page-token-renewed")));
        assertThat(jdbcTemplate.queryForObject("SELECT details FROM audit_logs WHERE action = 'ACCOUNT_RELINKED'", String.class))
                .contains("\"restored\":true").contains("\"trigger\":\"sign-in\"");

        // The person no longer shares the Page with the dashboard (unticked in Facebook's dialog): it is not listed, and
        // asked for by its id, Graph refuses it with code 100 (as for a real unshared Page on 2026-11-20).
        StubMapping notListed = WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1).willReturn(graphJson("""
                {"data":[{"id":"%s","name":"Moderated Page","tasks":["MODERATE"]}]}""".formatted(OTHER_PAGE_ID))));
        StubMapping refused = WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,access_token"))
                .willReturn(graphError(400, 100, "(#100) Object does not exist, cannot be loaded due to missing permission")));
        callback(startReconnect(session, connected.connectionId()));
        Map<String, Object> lost = pageAccount(accountId);
        assertThat(lost.get("status")).isEqualTo("PERMISSION_MISSING");
        assertThat((String) lost.get("status_reason")).contains("Facebook no longer shares this Page with Page Owner")
                .contains("one list of shared Pages for each profile").contains("tick this Page together");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'ACCOUNT_ACCESS_LOST'",
                Integer.class)).isEqualTo(1);

        // The connection itself stays usable: a refused Page is never taken as a broken sign-in.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connected.connectionId())).isEqualTo("ACTIVE");

        // Ticked again on Facebook's screen (Change shared Pages on Facebook): the Page comes back by itself.
        WIREMOCK.removeStub(notListed);
        WIREMOCK.removeStub(refused);
        callback(startReconnect(session, connected.connectionId()));
        Map<String, Object> back = pageAccount(accountId);
        assertThat(back.get("status")).isEqualTo("ACTIVE");
        assertThat(back.get("status_reason")).isNull();
    }

    @Test
    void allCurrentAndFuturePagesKeepsAddedPagesThatFacebookDoesNotList() throws Exception {
        Connected connected = connect();
        UUID accountId = addPage(connected);
        // Seen on 2026-11-20: with "all current and future Pages" the token names no Page (no target_ids), and
        // /me/accounts leaves out business-portfolio Pages, so neither list names the added Page.
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1).willReturn(graphJson("{\"data\":[]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1)
                .withQueryParam("input_token", equalTo(USER_TOKEN))
                .willReturn(graphJson("""
                        {"data":{"app_id":"test-app-id","type":"USER","user_id":"%s","is_valid":true,"expires_at":%d,
                         "data_access_expires_at":%d,
                         "scopes":["pages_show_list","pages_read_engagement","read_insights","public_profile"],
                         "granular_scopes":[{"scope":"pages_show_list"},{"scope":"pages_read_engagement"}]}}"""
                        .formatted(FB_USER_ID, tokenExpiresAt, dataAccessExpiresAt))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,username,picture,followers_count,fan_count"))
                .willReturn(graphJson("{\"id\":\"%s\",\"name\":\"Analyzed Page\",\"followers_count\":5400}".formatted(PAGE_ID))));

        callback(startReconnect(connected.session(), connected.connectionId()));

        // Facebook still hands out the Page token, so the Page keeps syncing and is never reported as lost.
        Map<String, Object> page = pageAccount(accountId);
        assertThat(page.get("status")).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'ACCOUNT_ACCESS_LOST'",
                Integer.class)).isZero();
        // The Page list shows it as added.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].externalAccountId").value(PAGE_ID))
                .andExpect(jsonPath("$.items[0].alreadyAdded").value(true));
    }

    @Test
    void pagesAreReadAcrossGraphResultPagesWithTheirCounts() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1)
                .withQueryParam("fields", containing("followers_count,fan_count"))
                .willReturn(graphJson("""
                        {"data":[{"id":"%s","name":"Analyzed Page","tasks":["ANALYZE"],"followers_count":5400,"fan_count":5100}],
                         "paging":{"cursors":{"before":"a","after":"cursor-2"},"next":"https://graph.facebook.com/next"}}"""
                        .formatted(PAGE_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1).withQueryParam("after", equalTo("cursor-2"))
                .willReturn(graphJson("""
                        {"data":[{"id":"%s","name":"Small Page","tasks":["ANALYZE"],"followers_count":42}],
                         "paging":{"cursors":{"before":"c","after":"d"}}}""".formatted(OTHER_PAGE_ID))));
        Connected connected = connect();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].statistics[0].code").value("followers"))
                .andExpect(jsonPath("$.items[0].statistics[1].value").value(5100))
                .andExpect(jsonPath("$.items[1].displayName").value("Small Page"))
                .andExpect(jsonPath("$.items[1].statistics.length()").value(1));
    }

    @Test
    void aSharedPageThatFacebookLeavesOutOfThePageListIsReadByItsIdAndSyncs() throws Exception {
        // Seen with a real business-portfolio Page (2026-11-20): debug_token lists the Page the person shared under
        // pages_show_list, while /me/accounts returns no Page at all.
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/accounts")).atPriority(1).willReturn(graphJson("{\"data\":[]}")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1)
                .withQueryParam("input_token", equalTo(USER_TOKEN))
                .willReturn(graphJson("""
                        {"data":{"app_id":"test-app-id","type":"USER","user_id":"%s","is_valid":true,"expires_at":%d,
                         "data_access_expires_at":%d,
                         "scopes":["pages_show_list","pages_read_engagement","read_insights","public_profile"],
                         "granular_scopes":[{"scope":"pages_show_list","target_ids":["%s","%s","%s"]},
                                            {"scope":"pages_read_engagement","target_ids":["%s","%s"]}]}}"""
                        .formatted(FB_USER_ID, tokenExpiresAt, dataAccessExpiresAt, PAGE_ID, OTHER_PAGE_ID, REFUSED_PAGE_ID,
                                PAGE_ID, REFUSED_PAGE_ID))));
        // Shared and ticked, yet Graph refuses even its name: the person has no role on it (real AMS Page, 2026-11-26).
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + REFUSED_PAGE_ID)).atPriority(1)
                .willReturn(graphError(400, 10, "(#10) This endpoint requires the 'pages_read_engagement' permission")));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,username,picture,followers_count,fan_count"))
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN))
                .willReturn(graphJson("{\"id\":\"%s\",\"name\":\"Business Page\",\"followers_count\":13067,\"fan_count\":13067}"
                        .formatted(PAGE_ID))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + OTHER_PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,username,picture,followers_count,fan_count"))
                .willReturn(graphJson("{\"id\":\"%s\",\"name\":\"Shared Without Engagement\"}".formatted(OTHER_PAGE_ID))));

        Connected connected = connect();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + REFUSED_PAGE_ID + "')].eligible", hasItem(false)))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + REFUSED_PAGE_ID + "')].ineligibleReason",
                        hasItem(containsString("refuses its data to your Facebook profile (code 10)"))))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + PAGE_ID + "')].displayName", hasItem("Business Page")))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + PAGE_ID + "')].eligible", hasItem(true)))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + OTHER_PAGE_ID + "')].eligible", hasItem(false)))
                .andExpect(jsonPath("$.items[?(@.externalAccountId=='" + OTHER_PAGE_ID + "')].ineligibleReason",
                        hasItem(containsString("engagement data"))));

        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PAGE_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andReturn();
        UUID accountId = UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));

        // The Page token comes from the same /{page-id}?fields=id,access_token request as for any other Page.
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(3);
    }

    @Test
    void cancellingTheFacebookDialogConnectsNothingAndKeepsTheReason() throws Exception {
        Session session = registerAndLogin();
        Started started = start(session);
        // What Facebook sends when the person chooses Cancel (or closes the dialog).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/callback")
                        .param("state", started.state()).param("error", "access_denied").param("error_code", "200")
                        .param("error_description", "Permissions error").param("error_reason", "user_denied")
                        .cookie(started.binding()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "http://localhost:3000/platforms?oauthError=oauth-consent-denied"
                        + "&platform=facebook&platformError=access_denied"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT details FROM audit_logs WHERE action = 'OAUTH_CALLBACK_REJECTED'", String.class))
                .contains("\"platformError\":\"access_denied\"")
                .contains("Permissions error (reason: user_denied)");
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(GRAPH + "/oauth/access_token")));
        // The state was used up by the cancelled attempt.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/facebook/callback")
                        .param("state", started.state()).param("code", "fb-auth-code").cookie(started.binding()))
                .andExpect(header().string("Location", containsString("oauthError=oauth-state-invalid")));
    }

    @Test
    void aDeclinedInsightsPermissionIsReportedAndReconnectAsksForItAgain() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/me/permissions")).atPriority(1).willReturn(graphJson("""
                {"data":[{"permission":"pages_show_list","status":"granted"},
                         {"permission":"pages_read_engagement","status":"granted"},
                         {"permission":"read_insights","status":"declined"}]}""")));
        Session session = registerAndLogin();
        String location = callback(start(session));
        assertThat(location).endsWith("/select?result=insufficient-scope");
        UUID connectionId = connectionIdFrom(location);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}", connectionId)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_SCOPE"))
                .andExpect(jsonPath("$.missingScopes[0]").value("read_insights"));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect", connectionId)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("auth_type=rerequest")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("read_insights")));
    }

    @Test
    void aTokenForAnotherAppIsRefusedAndAnUnavailableInspectionIsNotFatal() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1).willReturn(graphJson("""
                {"data":{"app_id":"another-app","user_id":"%s","is_valid":true,"expires_at":0}}""".formatted(FB_USER_ID))));
        Session session = registerAndLogin();
        assertThat(callback(start(session))).contains("oauthError=platform-token-exchange-failed");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isZero();

        // Meta could not inspect the token: the connection is saved and its end date is simply unknown.
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/debug_token")).atPriority(1)
                .willReturn(aResponse().withStatus(503)));
        assertThat(callback(start(session))).endsWith("/select?result=connected");
        Map<String, Object> credential = jdbcTemplate.queryForMap(
                "SELECT access_token_expires_at, refresh_token_expires_at FROM oauth_credentials WHERE kind = 'USER'");
        assertThat(credential.get("refresh_token_expires_at")).isNull();
        assertThat(credential.get("access_token_expires_at")).isNotNull();
    }

    @Test
    void retiredInsightMetricIsSkippedWithoutLosingTheOthers() throws Exception {
        String invalidMetric = "{\"error\":{\"message\":\"(#100) The value must be a valid insights metric\","
                + "\"type\":\"OAuthException\",\"code\":100}}";
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .withQueryParam("metric", matching(".*,.*"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json").withBody(invalidMetric)));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(1)
                .withQueryParam("metric", equalTo("page_video_views"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json").withBody(invalidMetric)));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(2)
                .withQueryParam("metric", equalTo("page_media_view"))
                .willReturn(graphJson(insightsJson("page_media_view"))));
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights")).atPriority(3)
                .willReturn(graphJson("{\"data\":[]}")));

        Connected connected = connect();
        UUID accountId = addPage(connected);
        syncWorker.runOnce();

        Map<String, Object> job = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM sync_jobs WHERE platform_account_id = ?", accountId);
        assertThat(job.get("status")).isEqualTo("PARTIAL");
        assertThat(job.get("error_message").toString()).contains("page_video_views");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.views' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'facebook.video_views' AND m.platform_account_id = ?""", Integer.class, accountId)).isZero();
        // The rejected metric was asked for alone once; the later 89-day chunks of the backfill left it out.
        assertThat(WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                .withQueryParam("metric", equalTo("page_video_views")))).hasSize(1);
        List<String> batches = WIREMOCK.findAll(getRequestedFor(urlPathEqualTo(GRAPH + "/" + PAGE_ID + "/insights"))
                        .withQueryParam("metric", matching(".*,.*"))).stream()
                .sorted(java.util.Comparator.comparing(r -> r.getLoggedDate()))
                .map(r -> r.queryParameter("metric").firstValue()).toList();
        assertThat(batches).hasSizeGreaterThan(1);
        assertThat(batches.getFirst()).contains("page_video_views");
        assertThat(batches.subList(1, batches.size())).allSatisfy(m -> assertThat(m).doesNotContain("page_video_views"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.video_views')].state", hasItem("UNSUPPORTED")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.video_views')].reason",
                        hasItem(containsString("page_video_views"))))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='facebook.views')].available", hasItem(true)));
    }

    @Test
    void revokedTokenMarksThePageForReauthorizationAndThrottlingRequeues() throws Exception {
        Connected connected = connect();
        UUID accountId = addPage(connected);
        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withHeader("X-Business-Use-Case-Usage",
                                "{\"" + PAGE_ID + "\":[{\"type\":\"pages\",\"call_count\":100,\"estimated_time_to_regain_access\":12}]}")
                        .withBody("{\"error\":{\"message\":\"(#80001) There have been too many calls\",\"code\":80001}}")));
        syncWorker.runOnce();
        Map<String, Object> job = jdbcTemplate.queryForMap("""
                SELECT status, next_attempt_at > now() + interval '10 minutes' AS deferred FROM sync_jobs
                WHERE platform_account_id = ?""", accountId);
        assertThat(job.get("status")).isEqualTo("QUEUED");
        assertThat(job.get("deferred")).isEqualTo(true);

        WIREMOCK.stubFor(get(urlPathEqualTo(GRAPH + "/" + PAGE_ID)).atPriority(1)
                .withQueryParam("fields", equalTo("id,name,followers_count,fan_count"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"Error validating access token\",\"type\":\"OAuthException\","
                                + "\"code\":190,\"error_subcode\":460}}")));
        // Meta's 12 minutes pass: for the job and for the usage pause the throttling response started.
        jdbcTemplate.update("UPDATE sync_jobs SET next_attempt_at = now() - interval '1 second' WHERE platform_account_id = ?",
                accountId);
        usageGuard.reset();
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("NEEDS_REAUTH");
        assertThat(jdbcTemplate.queryForObject("SELECT error_code FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("TOKEN_INVALID");
    }

    @Test
    void deauthorizeCallbackDisconnectsButKeepsHistory() throws Exception {
        Connected connected = connect();
        UUID accountId = addPage(connected);
        syncWorker.runOnce();

        mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/meta/deauthorize")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("signed_request", signedRequest(FB_USER_ID, "wrong-secret")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid-signed-request"));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections", String.class)).isEqualTo("ACTIVE");

        mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/meta/deauthorize")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("signed_request", signedRequest(FB_USER_ID, APP_SECRET)))
                .andExpect(status().isOk());

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections", String.class))
                .isEqualTo("DISCONNECTED");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("NEEDS_REAUTH");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ?",
                Integer.class, accountId)).isPositive();
    }

    @Test
    void dataDeletionCallbackPurgesDataAndReportsStatus() throws Exception {
        Connected connected = connect();
        UUID accountId = addPage(connected);
        syncWorker.runOnce();
        // The owner disconnected earlier (history kept); the deletion request must still remove the data.
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isNoContent());
        WIREMOCK.verify(deleteRequestedFor(urlPathEqualTo(GRAPH + "/me/permissions"))
                .withHeader("Authorization", equalTo("Bearer " + USER_TOKEN)));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ?",
                Integer.class, accountId)).isPositive();

        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/meta/data-deletion")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("signed_request", signedRequest(FB_USER_ID, APP_SECRET)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.confirmation_code").isNotEmpty())
                .andExpect(jsonPath("$.url", containsString("/api/public/data-deletion/")))
                .andReturn();
        String code = JsonPath.read(result.getResponse().getContentAsString(), "$.confirmation_code");

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ?",
                Integer.class, accountId)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM content_items WHERE platform_account_id = ?",
                Integer.class, accountId)).isZero();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/public/data-deletion/{code}", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/public/data-deletion/{code}", "unknown-code"))
                .andExpect(status().isNotFound());
    }

    /** Builds a Meta signed_request: base64url(HMAC-SHA256(payload)) + "." + base64url(payload JSON). */
    static String signedRequest(String userId, String secret) {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String payload = encoder.encodeToString("""
                {"algorithm":"HMAC-SHA256","issued_at":%d,"user_id":"%s"}"""
                .formatted(Instant.now().getEpochSecond(), userId).getBytes(StandardCharsets.UTF_8));
        byte[] signature = HexFormat.of().parseHex(GraphApiClient.hmacSha256Hex(secret, payload));
        return encoder.encodeToString(signature) + "." + payload;
    }
}
