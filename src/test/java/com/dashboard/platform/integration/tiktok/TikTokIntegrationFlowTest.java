package com.dashboard.platform.integration.tiktok;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.analytics.service.DataRetentionService;
import com.dashboard.platform.oauth.service.CallbackRelayProbe;
import com.dashboard.platform.support.AbstractIntegrationTest;
import com.dashboard.platform.synchronization.scheduler.SyncWorker;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * End-to-end TikTok Login Kit + Display API v2 flow against a WireMock stand-in for TikTok's authorization page and
 * {@code open.tiktokapis.com}. No real TikTok app, account or credential is used. The redirect URI is an https tunnel
 * (as with ngrok on a local dashboard), so every sign-in passes through the callback relay.
 */
class TikTokIntegrationFlowTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String OPEN_ID = "-000AbCdEfGhIjKlMn";
    static final String CLIENT_SECRET = "test-tiktok-secret";
    static final String TUNNEL_HOST = "example-dev.ngrok-free.app";
    static final String REDIRECT_URI = "https://" + TUNNEL_HOST + "/api/integrations/tiktok/callback";
    static final String ALL_SCOPES = "user.info.basic,user.info.profile,user.info.stats,video.list";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void platformUrls(DynamicPropertyRegistry registry) {
        registry.add("pdd.platforms.tiktok.client-key", () -> "test-tiktok-key");
        registry.add("pdd.platforms.tiktok.client-secret", () -> CLIENT_SECRET);
        registry.add("pdd.platforms.tiktok.redirect-uri", () -> REDIRECT_URI);
        registry.add("pdd.platforms.tiktok.authorize-url", () -> WIREMOCK.baseUrl() + "/v2/auth/authorize/");
        registry.add("pdd.platforms.tiktok.api-base-url", WIREMOCK::baseUrl);
    }

    @Autowired
    SyncWorker syncWorker;

    @Autowired
    DataRetentionService dataRetentionService;

    /** The tunnel check before a sign-in; the test tunnel host does not exist, so it passes unless a test stubs it. */
    @MockitoSpyBean
    CallbackRelayProbe relayProbe;

    LocalDate today;

    @BeforeEach
    void stubTikTok() {
        WIREMOCK.resetAll();
        today = LocalDate.now(ZoneOffset.UTC);
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(json(200, token("act.initial", "rft.initial", ALL_SCOPES))));
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("refresh_token=rft.initial"))
                .willReturn(json(200, token("act.refreshed", "rft.rotated", ALL_SCOPES))));
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("refresh_token=rft.rotated"))
                .willReturn(json(200, token("act.refreshed2", "rft.rotated2", ALL_SCOPES))));
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/revoke/")).willReturn(json(200, "{}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/user/info/")).willReturn(json(200, """
                {"data":{"user":{"open_id":"%s","union_id":"union-1","avatar_url":"https://p16.example/a.jpeg",
                 "avatar_url_100":"https://p16.example/a100.jpeg","display_name":"Creator One","username":"creatorone",
                 "is_verified":false,"bio_description":"Short videos","follower_count":1520,"following_count":31,
                 "likes_count":48210,"video_count":2}},
                 "error":{"code":"ok","message":"","log_id":"20261130000000000000001"}}""".formatted(OPEN_ID))));
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/video/list/")).willReturn(json(200, """
                {"data":{"videos":[
                  {"id":"7400000000000000002","create_time":1795000000,"title":"Behind the scenes","video_description":"Behind the scenes #bts",
                   "duration":21,"cover_image_url":"https://p16.example/c2.jpeg","share_url":"https://www.tiktok.com/@creatorone/video/7400000000000000002",
                   "view_count":1200,"like_count":90,"comment_count":4,"share_count":1},
                  {"id":"7400000000000000001","create_time":1794000000,"title":"","video_description":"Launch day",
                   "duration":15,"cover_image_url":"https://p16.example/c1.jpeg","share_url":"https://www.tiktok.com/@creatorone/video/7400000000000000001",
                   "view_count":5000,"like_count":400,"comment_count":30,"share_count":12}],
                 "cursor":1794000000000,"has_more":false},
                 "error":{"code":"ok","message":"","log_id":"20261130000000000000002"}}""")));
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json; charset=utf-8").withBody(body);
    }

    static String token(String access, String refresh, String scopes) {
        return """
                {"access_token":"%s","expires_in":86400,"open_id":"%s","refresh_expires_in":31536000,
                 "refresh_token":"%s","scope":"%s","token_type":"Bearer"}""".formatted(access, OPEN_ID, refresh, scopes);
    }

    static String apiError(String code) {
        return "{\"data\":{},\"error\":{\"code\":\"" + code + "\",\"message\":\"m\",\"log_id\":\"20261130000000000000009\"}}";
    }

    record Connected(Session session, UUID connectionId) {
    }

    /** The PKCE challenge of the last consent URL. */
    String codeChallenge;

    /** Connect TikTok → consent → callback on the tunnel host → relayed to PUBLIC_BASE_URL → connection. */
    Connected connect() throws Exception {
        return connect(registerAndLogin(), ALL_SCOPES, "connected");
    }

    Connected connect(Session session, String grantedScopes, String expectedResult) throws Exception {
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("client_key=test-tiktok-key")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("scope=" + ALL_SCOPES)))
                .andExpect(jsonPath("$.authorizationUrl", containsString("response_type=code")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("disable_auto_auth=1")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("redirect_uri=" + REDIRECT_URI + "&")))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        var query = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
        String state = query.getFirst("state");
        // TikTok's PKCE: hex SHA-256 of the verifier (its page refuses a localhost redirect URI without one).
        assertThat(query.getFirst("code_challenge")).matches("[0-9a-f]{64}");
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256");
        codeChallenge = query.getFirst("code_challenge");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");
        URI relayed = relay(state, grantedScopes);
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get(relayed).cookie(binding))
                .andExpect(status().isFound())
                .andReturn();
        String location = callback.getResponse().getHeader("Location");
        assertThat(location).endsWith("/select?result=" + expectedResult);
        return new Connected(session, UUID.fromString(location.replaceAll(".*/connections/([^/]+)/select.*", "$1")));
    }

    /** TikTok redirects the browser to the tunnel; the backend sends it on to PUBLIC_BASE_URL without processing. */
    URI relay(String state, String grantedScopes) throws Exception {
        MvcResult tunnel = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/callback")
                        .header("X-Forwarded-Host", TUNNEL_HOST).header("X-Forwarded-Proto", "https")
                        .param("code", "tt-auth-code").param("scopes", grantedScopes).param("state", state))
                .andExpect(status().isSeeOther())
                .andReturn();
        assertThat(tunnel.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(tunnel.getResponse().getHeader("Set-Cookie")).isNull();
        String location = tunnel.getResponse().getHeader("Location");
        assertThat(location).startsWith("http://localhost:3000/api/integrations/tiktok/callback?")
                .contains("code=tt-auth-code").contains("state=");
        return URI.create(location);
    }

    UUID addAccount(Connected connected) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].externalAccountId").value(OPEN_ID))
                .andExpect(jsonPath("$.items[0].displayName").value("Creator One"))
                .andExpect(jsonPath("$.items[0].handle").value("@creatorone"))
                .andExpect(jsonPath("$.items[0].eligible").value(true));
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + OPEN_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andReturn();
        return UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));
    }

    BigDecimal metric(UUID accountId, String code, LocalDate day) {
        return jdbcTemplate.query("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = ? AND m.platform_account_id = ? AND m.period_end = ?""",
                rs -> rs.next() ? rs.getBigDecimal(1).stripTrailingZeros() : null, code, accountId, day);
    }

    void manualSync(Connected connected, UUID accountId) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isAccepted());
        while (syncWorker.runOnce() > 0) {
            // run every queued job (the manual sync may queue a statistics refresh beside it)
        }
    }

    @Test
    void connectSelectSyncAndReadAccountAnalytics() throws Exception {
        Connected connected = connect();
        String bearer = connected.session().bearer();
        // Form-encoded code exchange with the exact registered (tunnel) redirect URI.
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v2/oauth/token/"))
                .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))
                .withRequestBody(containing("client_key=test-tiktok-key"))
                .withRequestBody(containing("client_secret=" + CLIENT_SECRET))
                .withRequestBody(containing("code=tt-auth-code"))
                .withRequestBody(containing("grant_type=authorization_code"))
                .withRequestBody(containing("redirect_uri=https%3A%2F%2F" + TUNNEL_HOST + "%2Fapi%2Fintegrations%2Ftiktok%2Fcallback")));
        // The verifier sent with the code is the one whose hex SHA-256 was the consent URL's challenge.
        String exchange = WIREMOCK.findAll(postRequestedFor(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("grant_type=authorization_code"))).getLast().getBodyAsString();
        String verifier = UriComponentsBuilder.fromUriString("?" + exchange).build().getQueryParams()
                .getFirst("code_verifier");
        assertThat(verifier).matches("[A-Za-z0-9._~-]{43,128}");
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)))).isEqualTo(codeChallenge);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", bearer))
                .andExpect(jsonPath("$.items[0].platform").value("TIKTOK"))
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].externalUserName").value("Creator One"))
                .andExpect(jsonPath("$.items[0].authorizationExpiresAt").isNotEmpty());

        UUID accountId = addAccount(connected);
        assertThat(syncWorker.runOnce()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/user/info/"))
                .withHeader("Authorization", equalTo("Bearer act.initial"))
                .withQueryParam("fields", containing("follower_count")));
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v2/video/list/"))
                .withHeader("Authorization", equalTo("Bearer act.initial"))
                .withQueryParam("fields", containing("view_count"))
                .withRequestBody(matchingJsonPath("$.max_count", equalTo("20"))));

        // Today's snapshot of the counts; the summed views of the whole public list; no measured change yet.
        assertThat(metric(accountId, "tiktok.followers", today)).isEqualByComparingTo("1520");
        assertThat(metric(accountId, "tiktok.following", today)).isEqualByComparingTo("31");
        assertThat(metric(accountId, "tiktok.total_likes", today)).isEqualByComparingTo("48210");
        assertThat(metric(accountId, "tiktok.public_videos", today)).isEqualByComparingTo("2");
        assertThat(metric(accountId, "tiktok.total_video_views", today)).isEqualByComparingTo("6200");
        // Engagements: likes + comments + shares of every public video (90+4+1 and 400+30+12).
        assertThat(metric(accountId, "tiktok.total_engagements", today)).isEqualByComparingTo("537");
        assertThat(metric(accountId, "tiktok.likes", today)).isNull();
        assertThat(metric(accountId, "tiktok.video_views", today)).isNull();
        // The current name and avatar come with every sync (TikTok avatar URLs expire).
        assertThat(jdbcTemplate.queryForMap(
                "SELECT display_name, handle, avatar_url, reporting_timezone FROM platform_accounts WHERE id = ?", accountId))
                .containsEntry("display_name", "Creator One").containsEntry("handle", "@creatorone")
                .containsEntry("avatar_url", "https://p16.example/a100.jpeg")
                // An IANA name the browser's Intl accepts (Java's ZoneOffset.UTC id would be "Z").
                .containsEntry("reporting_timezone", "UTC");

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='7400000000000000001')].title", hasItem("Launch day")))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='7400000000000000001')].metrics['tiktok.video.views'].value",
                        hasItem(5000.0)))
                // The caption comes with each video (and is the title when TikTok has none).
                .andExpect(jsonPath("$.items[?(@.externalContentId=='7400000000000000002')].description",
                        hasItem("Behind the scenes #bts")))
                .andExpect(jsonPath("$.items[?(@.externalContentId=='7400000000000000001')].description",
                        hasItem("Launch day")));

        // The next UTC day: the dashboard measures the change since the newest snapshot of the day before.
        LocalDate yesterday = today.minusDays(1);
        jdbcTemplate.update("""
                UPDATE platform_account_sync_state SET state_value = ? WHERE platform_account_id = ? AND state_key = ?""",
                yesterday + "|48000", accountId, "tiktok.last.tiktok.total_likes");
        jdbcTemplate.update("""
                UPDATE platform_account_sync_state SET state_value = ? WHERE platform_account_id = ? AND state_key = ?""",
                yesterday + "|5700", accountId, "tiktok.last.tiktok.total_video_views");
        manualSync(connected, accountId);
        assertThat(metric(accountId, "tiktok.likes", today)).isEqualByComparingTo("210");
        assertThat(metric(accountId, "tiktok.video_views", today)).isEqualByComparingTo("500");

        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("compare", "PREVIOUS_PERIOD")
                        .param("metrics", "tiktok.video_views,tiktok.followers,tiktok.likes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.metricCode=='tiktok.video_views')].current.value", hasItem(500.0)))
                .andExpect(jsonPath("$.items[?(@.metricCode=='tiktok.likes')].current.value", hasItem(210.0)))
                .andExpect(jsonPath("$.items[?(@.metricCode=='tiktok.followers')].current.value", hasItem(1520.0)));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("TIKTOK"));
    }

    @Test
    void videosTikTokNoLongerListsAreMarkedRemoved() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        syncWorker.runOnce();
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/video/list/")).atPriority(1).willReturn(json(200, """
                {"data":{"videos":[
                  {"id":"7400000000000000002","create_time":1795000000,"title":"Behind the scenes","view_count":1300,
                   "like_count":95,"comment_count":4,"share_count":1}],"cursor":1795000000000,"has_more":false},
                 "error":{"code":"ok","message":"","log_id":"x"}}""")));
        manualSync(connected, accountId);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT removed_at IS NOT NULL FROM content_items WHERE platform_account_id = ? AND external_content_id = ?""",
                Boolean.class, accountId, "7400000000000000001")).isTrue();
        assertThat(metric(accountId, "tiktok.total_video_views", today)).isEqualByComparingTo("1300");
        assertThat(metric(accountId, "tiktok.total_engagements", today)).isEqualByComparingTo("100");
    }

    @Test
    void engagementsNeedEveryCountAndCrossPlatformListsCanReadTheNewestSnapshot() throws Exception {
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/video/list/")).atPriority(1).willReturn(json(200, """
                {"data":{"videos":[
                  {"id":"7400000000000000003","create_time":1795000000,"title":"No comment count","view_count":800,
                   "like_count":60,"share_count":2}],"cursor":1795000000000,"has_more":false},
                 "error":{"code":"ok","message":"","log_id":"x"}}""")));
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        while (syncWorker.runOnce() > 0) {
            // the first sync, queued when the account was added
        }
        // A missing comment count is not taken as 0: the views total is recorded, the engagements total is not.
        assertThat(metric(accountId, "tiktok.total_video_views", today)).isEqualByComparingTo("800");
        assertThat(metric(accountId, "tiktok.total_engagements", today)).isNull();
        assertThat(jdbcTemplate.queryForList("SELECT error_message FROM sync_jobs WHERE platform_account_id = ?",
                String.class, accountId))
                .anySatisfy(message -> assertThat(message).contains("total engagements were not recorded"));

        // A range that ends two days before today's snapshot (YouTube's newest complete day runs that far behind) has
        // no TikTok values: lifetime values are read up to the day after the range...
        String bearer = connected.session().bearer();
        LocalDate rangeEnd = today.minusDays(2);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", bearer)
                        .param("from", today.minusDays(8).toString()).param("to", rangeEnd.toString()).param("sort", "VIEWS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].externalContentId").value("7400000000000000003"))
                .andExpect(jsonPath("$.items[0].metrics['tiktok.video.views']").doesNotExist());
        // ...unless the page asks for the newest saved values of current-totals platforms (snapshotThrough).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", bearer)
                        .param("from", today.minusDays(8).toString()).param("to", rangeEnd.toString()).param("sort", "VIEWS")
                        .param("snapshotThrough", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metrics['tiktok.video.views'].value").value(800.0))
                .andExpect(jsonPath("$.items[0].metrics['tiktok.video.views'].asOf").value(today.toString()));
    }

    @Test
    void aPeriodListsAndSumsUpTheVideosPublishedInIt() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        while (syncWorker.runOnce() > 0) {
            // the first sync, queued when the account was added
        }
        String bearer = connected.session().bearer();
        // "Behind the scenes" was published on Nov 18, 2026 (UTC), "Launch day" on Nov 6.
        String from = "2026-11-10T00:00:00Z";
        String before = "2026-11-20T00:00:00Z";

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("publishedFrom", from).param("publishedBefore", before))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].externalContentId").value("7400000000000000002"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString()).param("sort", "VIEWS")
                        .param("publishedFrom", from).param("publishedBefore", before))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1));

        // The period's videos summed up: their lifetime counts as of the newest saved day.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content/summary", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("publishedFrom", from).param("publishedBefore", before))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(1))
                .andExpect(jsonPath("$.asOf").value(today.toString()))
                .andExpect(jsonPath("$.metrics['tiktok.video.views'].total").value(1200.0))
                .andExpect(jsonPath("$.metrics['tiktok.video.likes'].total").value(90.0))
                .andExpect(jsonPath("$.metrics['tiktok.video.views'].items").value(1));
        // Without a publication window: every public video (1,200 + 5,000 views).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content/summary", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(2))
                .andExpect(jsonPath("$.metrics['tiktok.video.views'].total").value(6200.0));
        // Per publication day (UTC, TikTok's days): only days with videos, each with the sums of its videos' counts.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content/published", accountId).header("Authorization", bearer)
                        .param("from", "2026-11-01").param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asOf").value(today.toString()))
                .andExpect(jsonPath("$.days.length()").value(2))
                .andExpect(jsonPath("$.days[0].day").value("2026-11-06"))
                .andExpect(jsonPath("$.days[0].items").value(1))
                .andExpect(jsonPath("$.days[0].metrics['tiktok.video.views'].total").value(5000.0))
                .andExpect(jsonPath("$.days[1].day").value("2026-11-18"))
                .andExpect(jsonPath("$.days[1].metrics['tiktok.video.likes'].total").value(90.0));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content/published", accountId).header("Authorization", bearer)
                        .param("from", "2026-11-10").param("to", today.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(1))
                .andExpect(jsonPath("$.days[0].day").value("2026-11-18"));
        // A window without videos: none, and no sums.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content/summary", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("publishedFrom", "2026-11-19T00:00:00Z").param("publishedBefore", "2026-11-20T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(0))
                .andExpect(jsonPath("$.metrics").isEmpty());
    }

    @Test
    void dailyVideoValuesOlderThan90DaysKeepOnlyEachVideosNewestValue() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        while (syncWorker.runOnce() > 0) {
            // the first sync, queued when the account was added
        }
        UUID launch = jdbcTemplate.queryForObject("""
                SELECT id FROM content_items WHERE platform_account_id = ? AND external_content_id = '7400000000000000001'""",
                UUID.class, accountId);
        UUID behind = jdbcTemplate.queryForObject("""
                SELECT id FROM content_items WHERE platform_account_id = ? AND external_content_id = '7400000000000000002'""",
                UUID.class, accountId);
        // "Launch day": today plus older days; "Behind the scenes": only one day, older than the 90-day window.
        for (int daysAgo : new int[] {30, 100, 120}) {
            jdbcTemplate.update("""
                    INSERT INTO content_metrics (content_item_id, metric_definition_id, period_type, period_start, period_end,
                        value, access_basis, quality_flags, first_collected_at, collected_at)
                    SELECT content_item_id, metric_definition_id, period_type, period_start - ?, period_end - ?, value,
                        access_basis, quality_flags, first_collected_at, collected_at
                    FROM content_metrics WHERE content_item_id = ? AND period_start = ?""",
                    daysAgo, daysAgo, launch, today);
        }
        jdbcTemplate.update("UPDATE content_metrics SET period_start = period_start - 150, period_end = period_end - 150 "
                + "WHERE content_item_id = ?", behind);

        // Four counts per day: the 100- and 120-day-old days of "Launch day" go.
        assertThat(dataRetentionService.purgeOldContentHistory()).isEqualTo(8);
        assertThat(jdbcTemplate.queryForList("""
                SELECT DISTINCT period_start FROM content_metrics WHERE content_item_id = ? ORDER BY period_start""",
                LocalDate.class, launch)).containsExactly(today.minusDays(30), today);
        // The only values of a video are its newest ones, so they stay whatever their age.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM content_metrics WHERE content_item_id = ?",
                Integer.class, behind)).isEqualTo(4);
    }

    @Test
    void expiredAccessTokenIsRefreshedAndTheRotatedRefreshTokenIsUsedNextTime() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        syncWorker.runOnce();
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        manualSync(connected, accountId);
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("grant_type=refresh_token"))
                .withRequestBody(containing("refresh_token=rft.initial")));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/user/info/")).withHeader("Authorization",
                equalTo("Bearer act.refreshed")));

        // TikTok invalidates the old refresh token once it issues a new one: the next refresh must use the new one.
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        manualSync(connected, accountId);
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("refresh_token=rft.rotated")));
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/v2/oauth/token/"))
                .withRequestBody(containing("refresh_token=rft.initial")));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM sync_jobs WHERE platform_account_id = ? AND status <> 'SUCCEEDED'", Integer.class,
                accountId)).isZero();
    }

    @Test
    void apiErrorsAreMappedToThrottlingAndReauthorizationWhateverTheContentType() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/user/info/")).atPriority(1).willReturn(aResponse().withStatus(429)
                .withHeader("Content-Type", "text/plain").withHeader("Retry-After", "120")
                .withBody(apiError("rate_limit_exceeded"))));
        syncWorker.runOnce();
        Map<String, Object> job = jdbcTemplate.queryForMap("""
                SELECT status, next_attempt_at > now() + interval '90 seconds' AS deferred FROM sync_jobs
                WHERE platform_account_id = ?""", accountId);
        assertThat(job.get("status")).isEqualTo("QUEUED");
        assertThat(job.get("deferred")).isEqualTo(true);

        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/user/info/")).atPriority(1)
                .willReturn(json(401, apiError("access_token_invalid"))));
        jdbcTemplate.update("UPDATE sync_jobs SET next_attempt_at = now() - interval '1 second' WHERE platform_account_id = ?",
                accountId);
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("NEEDS_REAUTH");
    }

    @Test
    void aSignInWithoutTheStatsScopeIsInsufficientAndAsksOnlyForGrantedFields() throws Exception {
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/token/")).atPriority(1)
                .withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(json(200, token("act.basic", "rft.basic", "user.info.basic,video.list"))));
        Connected connected = connect(registerAndLogin(), "user.info.basic,video.list", "insufficient-scope");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/user/info/"))
                .withQueryParam("fields", notContaining("follower_count"))
                .withQueryParam("fields", notContaining("username")));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization",
                        connected.session().bearer()))
                .andExpect(jsonPath("$.items[0].status").value("INSUFFICIENT_SCOPE"))
                .andExpect(jsonPath("$.items[0].missingScopes", hasItem("user.info.stats")));
    }

    @Test
    void aRefusedCodeExchangeIsReportedToTheOwner() throws Exception {
        // As the live endpoint answers (checked 2026-11-30): HTTP 200 with an OAuth error body.
        WIREMOCK.stubFor(post(urlPathEqualTo("/v2/oauth/token/")).atPriority(1).willReturn(json(200, """
                {"error":"invalid_grant","error_description":"Authorization code is expired.","log_id":"x"}""")));
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/connect")
                .header("Authorization", session.bearer())).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get(relay(state, ALL_SCOPES))
                        .cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound()).andReturn();
        assertThat(callback.getResponse().getHeader("Location"))
                .contains("oauthError=platform-token-exchange-failed").contains("platform=tiktok");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isZero();
    }

    @Test
    void aCallbackOnTheDashboardHostIsProcessedThereAndAConsentErrorIsShown() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/connect")
                .header("Authorization", session.bearer())).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        // Not relayed (already on PUBLIC_BASE_URL's host): processed, and TikTok's error is passed to the UI.
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/callback")
                        .param("state", state).param("error", "access_denied")
                        .param("error_description", "The user denied the request")
                        .cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound()).andReturn();
        assertThat(callback.getResponse().getHeader("Location")).contains("oauthError=oauth-consent-denied")
                .contains("platformError=access_denied");
    }

    @Test
    void disconnectRevokesTheTikTokToken() throws Exception {
        Connected connected = connect();
        addAccount(connected);
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/platform-connections/{id}", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isNoContent());
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/v2/oauth/revoke/"))
                .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))
                .withRequestBody(containing("client_key=test-tiktok-key"))
                .withRequestBody(containing("token=act.initial")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();
    }

    @Test
    void aStoppedTunnelIsReportedBeforeTikTokAndARemovedAccountComesBackWithoutSigningIn() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        while (syncWorker.runOnce() > 0) {
            // the account's first sync, queued when it was added
        }
        String bearer = connected.session().bearer();
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isNoContent());

        // The tunnel was stopped: Connect explains it instead of sending the owner to TikTok and a dead address.
        Mockito.when(relayProbe.reachesThisDashboard(Mockito.any(), Mockito.any())).thenReturn(false);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/tiktok/connect").header("Authorization", bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", containsString(REDIRECT_URI)))
                .andExpect(jsonPath("$.detail", containsString("tunnel is not running")))
                .andExpect(jsonPath("$.detail", containsString("Choose accounts")));
        // Checked at each Connect: the first sign-in above, and this one.
        Mockito.verify(relayProbe, Mockito.times(2))
                .reachesThisDashboard(URI.create(REDIRECT_URI), URI.create("http://localhost:3000"));

        // The sign-in is still valid, so Choose accounts brings the account back with its stored values.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + OPEN_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].accountId").value(accountId.toString()));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class,
                accountId)).isNotEqualTo("REMOVED");
        assertThat(metric(accountId, "tiktok.followers", today)).isNotNull();
    }

    // ---- webhook -----------------------------------------------------------------------------------------------

    static String signature(long timestamp, String body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "t=" + timestamp + ",s=" + HexFormat.of().formatHex(
                mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void authorizationRemovedWebhookMarksTheConnectionRevokedAndAReconnectRestoresIt() throws Exception {
        Connected connected = connect();
        UUID accountId = addAccount(connected);
        syncWorker.runOnce();
        String body = """
                {"client_key":"test-tiktok-key","event":"authorization.removed","create_time":%d,
                 "user_openid":"%s","content":"{\\"reason\\": 1 }"}""".formatted(Instant.now().getEpochSecond(), OPEN_ID);
        long now = Instant.now().getEpochSecond();

        // Not signed by TikTok for this app, or too old: refused and nothing changes.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/tiktok").contentType(MediaType.APPLICATION_JSON)
                        .header("TikTok-Signature", signature(now, body, "another-secret")).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/tiktok").contentType(MediaType.APPLICATION_JSON)
                        .header("TikTok-Signature", signature(now - 3600, body, CLIENT_SECRET)).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/tiktok").contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connected.connectionId())).isEqualTo("ACTIVE");

        // Signed: the connection is revoked, the account waits for a Reconnect, the data is kept. Duplicates are fine.
        for (int delivery = 0; delivery < 2; delivery++) {
            mockMvc.perform(MockMvcRequestBuilders.post("/api/webhooks/tiktok").contentType(MediaType.APPLICATION_JSON)
                            .header("TikTok-Signature", signature(now, body, CLIENT_SECRET)).content(body))
                    .andExpect(status().isOk());
        }
        assertThat(jdbcTemplate.queryForMap("SELECT status, status_reason FROM platform_connections WHERE id = ?",
                connected.connectionId())).containsEntry("status", "REVOKED")
                .hasEntrySatisfying("status_reason", r -> assertThat((String) r).contains("disconnected the app in TikTok"));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("NEEDS_REAUTH");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE action = 'CONNECTION_REVOKED_BY_PLATFORM'""", Integer.class))
                .isEqualTo(1);
        assertThat(metric(accountId, "tiktok.followers", today)).isNotNull();

        // Reconnect with the same TikTok account: the connection is active again and the account syncs.
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect",
                        connected.connectionId()).header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk()).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        mockMvc.perform(MockMvcRequestBuilders.get(relay(state, ALL_SCOPES))
                        .cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connected.connectionId())).isEqualTo("ACTIVE");
        // The selection page then re-adds the account: same record, history kept.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + OPEN_ID + "\"]}"))
                .andExpect(jsonPath("$.results[0].outcome").value("RELINKED"))
                .andExpect(jsonPath("$.results[0].accountId").value(accountId.toString()));
        while (syncWorker.runOnce() > 0) {
            // the re-added account's sync
        }
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("ACTIVE");
    }
}
