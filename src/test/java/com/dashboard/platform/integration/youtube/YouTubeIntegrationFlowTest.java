package com.dashboard.platform.integration.youtube;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.analytics.service.DataRetentionService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.oauth.service.TokenManagementService;
import com.dashboard.platform.support.AbstractIntegrationTest;
import com.dashboard.platform.synchronization.scheduler.SyncWorker;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * End-to-end YouTube flow against WireMock stand-ins for Google OAuth, YouTube Data API v3, YouTube Analytics API v2
 * and YouTube Reporting API v1. No real platform or credential is used.
 */
class YouTubeIntegrationFlowTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String CHANNEL_ID = "UCaaaaaaaaaaaaaaaaaaaaaa";
    static final String PUBLIC_CHANNEL_ID = "UCbbbbbbbbbbbbbbbbbbbbbb";
    static final ZoneId PT = ZoneId.of("America/Los_Angeles");

    /**
     * The last day YouTube runs ask for: the newest calendar date anywhere (UTC+14; decision #67), one day after today
     * in Los Angeles for most of the day.
     */
    static LocalDate lastAsked() {
        return LocalDate.now(java.time.ZoneOffset.ofHours(14));
    }
    /** The test channels were created two years ago; history before that is never requested. */
    static final String CHANNEL_CREATED = LocalDate.now(PT).minusYears(2) + "T09:00:00Z";
    static final String REPORTING = "/reporting/v1";
    static final String UPLOADS = "UUaaaaaaaaaaaaaaaaaaaaaa";

    static {
        WIREMOCK.start();
    }

    @DynamicPropertySource
    static void platformUrls(DynamicPropertyRegistry registry) {
        String base = WIREMOCK.baseUrl();
        registry.add("pdd.platforms.youtube.api-key", () -> "test-api-key");
        registry.add("pdd.platforms.youtube.client-id", () -> "test-client-id");
        registry.add("pdd.platforms.youtube.client-secret", () -> "test-client-secret");
        registry.add("pdd.platforms.youtube.authorize-url", () -> base + "/o/oauth2/v2/auth");
        registry.add("pdd.platforms.youtube.token-url", () -> base + "/token");
        registry.add("pdd.platforms.youtube.revoke-url", () -> base + "/revoke");
        registry.add("pdd.platforms.youtube.userinfo-url", () -> base + "/userinfo");
        registry.add("pdd.platforms.youtube.data-api-base-url", () -> base + "/youtube/v3");
        registry.add("pdd.platforms.youtube.analytics-api-base-url", () -> base + "/v2");
        registry.add("pdd.platforms.youtube.reporting-api-base-url", () -> base + REPORTING);
    }

    @Autowired
    SyncWorker syncWorker;

    @Autowired
    com.dashboard.platform.synchronization.scheduler.SyncPlanner syncPlanner;

    @Autowired
    DataRetentionService dataRetentionService;

    @Autowired
    com.dashboard.platform.integration.youtube.client.YouTubeApiClient youTubeApiClient;

    /** Real behaviour unless a test stubs it; stubs are reset after each test. */
    @MockitoSpyBean
    TokenManagementService tokenManagementService;

    LocalDate yesterday;
    /** Creation times of the two stubbed reach reports (the newest one becomes the download watermark). */
    String olderReportCreated;
    String newerReportCreated;

    @BeforeEach
    void stubPlatform() {
        WIREMOCK.resetAll();
        yesterday = LocalDate.now(PT).minusDays(1);
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"ya29.test-access","expires_in":3599,"refresh_token":"1//test-refresh",
                         "scope":"openid https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly",
                         "token_type":"Bearer"}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(okJson("""
                        {"access_token":"ya29.refreshed","expires_in":3599,"token_type":"Bearer",
                         "scope":"https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/userinfo")).willReturn(okJson("""
                {"sub":"google-sub-123","email":"owner@example.com"}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo("/revoke")).willReturn(aResponse().withStatus(200)));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("mine", equalTo("true"))
                .willReturn(okJson(channelJson(CHANNEL_ID, "Owner Channel", "@ownerchannel", "1230", "500000", "42"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("id", equalTo(CHANNEL_ID))
                .willReturn(okJson(channelJson(CHANNEL_ID, "Owner Channel", "@ownerchannel", "1230", "500000", "42"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("forHandle", equalTo("@publicchannel"))
                .willReturn(okJson(channelJson(PUBLIC_CHANNEL_ID, "Public Channel", "@publicchannel", "98700", "12000000", "310"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("id", equalTo(PUBLIC_CHANNEL_ID))
                .willReturn(okJson(channelJson(PUBLIC_CHANNEL_ID, "Public Channel", "@publicchannel", "98700", "12000000", "310"))));
        // The channel's lists: one long video, one Short, no live streams; the uploads playlist holds both.
        String suffix = UPLOADS.substring(2);
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).willReturn(okJson("""
                {"items":[{"contentDetails":{"videoId":"vid00000001","videoPublishedAt":"2026-10-01T10:00:00Z"}},
                          {"contentDetails":{"videoId":"vid00000002","videoPublishedAt":"2026-10-15T10:00:00Z"}}]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).withQueryParam("playlistId", equalTo("UULF" + suffix))
                .willReturn(okJson("""
                        {"items":[{"contentDetails":{"videoId":"vid00000001","videoPublishedAt":"2026-10-01T10:00:00Z"}}]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).withQueryParam("playlistId", equalTo("UUSH" + suffix))
                .willReturn(okJson("""
                        {"items":[{"contentDetails":{"videoId":"vid00000002","videoPublishedAt":"2026-10-15T10:00:00Z"}}]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).withQueryParam("playlistId", equalTo("UULV" + suffix))
                .willReturn(aResponse().withStatus(404).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":404,\"message\":\"Not found.\",\"errors\":[{\"reason\":\"playlistNotFound\"}]}}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/videos")).willReturn(okJson("""
                {"items":[
                  {"id":"vid00000001","snippet":{"title":"First video","description":"All about the first video.",
                     "publishedAt":"2026-10-01T10:00:00Z"},
                   "statistics":{"viewCount":"1500","likeCount":"120","commentCount":"14"},
                   "contentDetails":{"duration":"PT1H2M3S"},"status":{"privacyStatus":"public"}},
                  {"id":"vid00000002","snippet":{"title":"Second video","description":"","publishedAt":"2026-10-15T10:00:00Z"},
                   "statistics":{"viewCount":"800","likeCount":"60","commentCount":"5"},
                   "contentDetails":{"duration":"PT45S"},"status":{"privacyStatus":"unlisted"}}]}""")));
        String d1 = yesterday.toString();
        String d2 = yesterday.minusDays(1).toString();
        String d3 = yesterday.minusDays(2).toString();
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"views"},{"name":"engagedViews"},{"name":"estimatedMinutesWatched"},
                          {"name":"averageViewDuration"},{"name":"averageViewPercentage"},{"name":"subscribersGained"},
                          {"name":"subscribersLost"},{"name":"likes"},{"name":"comments"},{"name":"shares"}],
                         "rows":[["%s",100,80,350,95,44.5,5,1,10,2,1],["%s",120,90,400,97,46,6,2,12,3,2],["%s",140,100,450,99,47.25,7,1,14,4,3]]}"""
                        .formatted(d3, d2, d1))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day,insightTrafficSourceType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"insightTrafficSourceType"},{"name":"views"},
                          {"name":"estimatedMinutesWatched"}],
                         "rows":[["%s","YT_SEARCH",60,240],["%s","EXT_URL",40,110]]}""".formatted(d1, d1))));
        // Card metrics have their own request (asked for per day like the other daily values).
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(2).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("cardImpressions,cardClicks,cardTeaserImpressions,cardTeaserClicks"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"cardImpressions"},{"name":"cardClicks"},
                          {"name":"cardTeaserImpressions"},{"name":"cardTeaserClicks"}],
                         "rows":[["%s",500,12,900,30],["%s",450,9,800,21]]}""".formatted(d2, d1))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("operatingSystem"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"operatingSystem"},{"name":"views"}],
                         "rows":[["ANDROID",250],["IOS",120],["WINDOWS",50]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("country"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"country"},{"name":"views"}],"rows":[["KH",120],["US",300],["FR",15]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("deviceType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"deviceType"},{"name":"views"}],"rows":[["DESKTOP",90],["MOBILE",330]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("insightTrafficSourceType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"insightTrafficSourceType"},{"name":"views"}],
                         "rows":[["EXT_URL",40],["YT_SEARCH",260],["SOME_NEW_SOURCE",3]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("ageGroup,gender"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"ageGroup"},{"name":"gender"},{"name":"viewerPercentage"}],
                         "rows":[["age18-24","female",41.5],["age25-34","male",58.5]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", absent())
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"views"}],"rows":[[999]]}""")));
        // Audience breakdowns added later; subscribed status fails like it does for some real channels.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("city"))
                .withQueryParam("sort", equalTo("-views")).withQueryParam("maxResults", equalTo("25"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"city"},{"name":"views"}],"rows":[["Paris",10],["Phnom Penh",80]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("creatorContentType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"creatorContentType"},{"name":"views"}],"rows":[["shorts",120],["videoOnDemand",300]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("insightPlaybackLocationType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"insightPlaybackLocationType"},{"name":"views"}],
                         "rows":[["EMBEDDED",50],["SHORTS_FEED",120],["WATCH",250]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("subscribedStatus"))
                .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":500,\"message\":\"An internal error has occurred.\"}}")));
        // Per-video analytics: lifetime values (the second video has never been watched), content type, daily values.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("video"))
                .withQueryParam("filters", equalTo("video==vid00000001,vid00000002"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"video"},{"name":"estimatedMinutesWatched"},{"name":"averageViewDuration"},
                          {"name":"averageViewPercentage"}],"rows":[["vid00000001",5000,120,45.5]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("video,creatorContentType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"video"},{"name":"creatorContentType"},{"name":"views"}],
                         "rows":[["vid00000001","videoOnDemand",1400],["vid00000002","shorts",800],["vid00000002","videoOnDemand",3]]}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day,video"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"video"},{"name":"views"},{"name":"estimatedMinutesWatched"},
                          {"name":"subscribersGained"},{"name":"subscribersLost"},{"name":"likes"},{"name":"comments"},
                          {"name":"shares"}],
                         "rows":[["%s","vid00000001",20,60,0,1,3,1,0],["%s","vid00000001",30,90,2,0,4,2,1],
                                 ["%s","vid00000002",15,10,0,0,-1,0,0]]}"""
                        .formatted(d2, d1, d1))));
        stubReachReports();
    }

    /** YouTube Reporting API: no job yet, one created on request, two daily reach reports (listed newest first). */
    void stubReachReports() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        olderReportCreated = now.minus(2, ChronoUnit.DAYS).toString();
        newerReportCreated = now.minus(1, ChronoUnit.DAYS).toString();
        LocalDate d1 = yesterday;
        LocalDate d2 = yesterday.minusDays(1);
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs")).willReturn(okJson("{}")));
        WIREMOCK.stubFor(post(urlPathEqualTo(REPORTING + "/jobs")).willReturn(okJson("""
                {"id":"job-reach-1","reportTypeId":"channel_reach_basic_a1","name":"Platform Data Dashboard reach"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")).willReturn(okJson("""
                {"reports":[
                  {"id":"r2","jobId":"job-reach-1","startTime":"%s","endTime":"%s","createTime":"%s","downloadUrl":"%s"},
                  {"id":"r1","jobId":"job-reach-1","startTime":"%s","endTime":"%s","createTime":"%s","downloadUrl":"%s"}]}"""
                .formatted(startOf(d1), startOf(d1.plusDays(1)), newerReportCreated,
                        WIREMOCK.baseUrl() + REPORTING + "/media/CHANNEL/r2?alt=media",
                        startOf(d2), startOf(d2.plusDays(1)), olderReportCreated,
                        WIREMOCK.baseUrl() + REPORTING + "/media/CHANNEL/r1?alt=media"))));
        String header = "date,channel_id,video_id,video_thumbnail_impressions,video_thumbnail_impressions_ctr\n";
        String b1 = d1.format(DateTimeFormatter.BASIC_ISO_DATE);
        String b2 = d2.format(DateTimeFormatter.BASIC_ISO_DATE);
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/media/CHANNEL/r1")).willReturn(aResponse()
                .withHeader("Content-Type", "application/octet-stream")
                .withBody(header + b2 + "," + CHANNEL_ID + ",vid00000001,1000,4.5\n"
                        + b2 + "," + CHANNEL_ID + ",vid00000002,500,2.0\n")));
        // The newer file also lists a deleted video: it counts for the channel, not as a video of its own.
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/media/CHANNEL/r2")).willReturn(aResponse()
                .withHeader("Content-Type", "application/octet-stream")
                .withBody(header + b1 + "," + CHANNEL_ID + ",vid00000001,1200,5.0\n"
                        + b1 + "," + CHANNEL_ID + ",vid00000002,300,1.5\n"
                        + b1 + "," + CHANNEL_ID + ",vidDELETED00,100,0.5\n")));
    }

    static String startOf(LocalDate day) {
        return day.atStartOfDay(PT).toInstant().toString();
    }

    Map<String, String> syncState(UUID accountId) {
        Map<String, String> state = new java.util.HashMap<>();
        jdbcTemplate.query("SELECT state_key, state_value FROM platform_account_sync_state WHERE platform_account_id = ?",
                rs -> {
                    state.put(rs.getString(1), rs.getString(2));
                }, accountId);
        return state;
    }

    static String channelJson(String id, String title, String handle, String subscribers, String views, String videos) {
        return """
                {"items":[{"id":"%s","snippet":{"title":"%s","customUrl":"%s","publishedAt":"%s",
                  "thumbnails":{"default":{"url":"https://img.example/a.jpg"}}},
                  "statistics":{"viewCount":"%s","subscriberCount":"%s","hiddenSubscriberCount":false,"videoCount":"%s"},
                  "contentDetails":{"relatedPlaylists":{"uploads":"UUaaaaaaaaaaaaaaaaaaaaaa"}}}]}"""
                .formatted(id, title, handle, CHANNEL_CREATED, views, subscribers, videos);
    }

    record Connected(Session session, UUID connectionId) {
    }

    Connected connect() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authorizationUrl", containsString("/o/oauth2/v2/auth")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("code_challenge_method=S256")))
                .andExpect(jsonPath("$.authorizationUrl", containsString("access_type=offline")))
                .andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");
        assertThat(binding).isNotNull();
        assertThat(binding.isHttpOnly()).isTrue();

        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback")
                        .param("state", state).param("code", "auth-code-123").cookie(binding))
                .andExpect(status().isFound())
                .andReturn();
        String location = callback.getResponse().getHeader("Location");
        assertThat(location).startsWith("http://localhost:3000/platforms/connections/").endsWith("/select?result=connected");
        UUID connectionId = UUID.fromString(location.replaceAll(".*/connections/([^/]+)/select.*", "$1"));
        return new Connected(session, connectionId);
    }

    UUID addChannel(Connected connected) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].externalAccountId").value(CHANNEL_ID))
                .andExpect(jsonPath("$.items[0].alreadyAdded").value(false))
                .andExpect(jsonPath("$.items[0].eligible").value(true))
                // Channel counts as YouTube reports them, to help the owner choose.
                .andExpect(jsonPath("$.items[0].statistics[?(@.code=='subscribers')].value", hasItem(1230)))
                .andExpect(jsonPath("$.items[0].statistics[?(@.code=='views')].value", hasItem(500000)))
                .andExpect(jsonPath("$.items[0].statistics[?(@.code=='videos')].value", hasItem(42)));
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connected.connectionId())
                        .header("Authorization", connected.session().bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + CHANNEL_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andExpect(jsonPath("$.results[0].syncJobId").exists())
                .andReturn();
        return UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));
    }

    @Test
    void connectSelectSyncAndReadAnalytics() throws Exception {
        Connected connected = connect();
        String bearer = connected.session().bearer();

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].externalUserName").value("Owner Channel"))
                .andExpect(jsonPath("$.items[0].missingScopes").isEmpty());

        // Tokens are stored encrypted, never in plain text.
        List<byte[]> stored = jdbcTemplate.queryForList("SELECT access_token_enc FROM oauth_credentials", byte[].class);
        assertThat(stored).hasSize(1);
        assertThat(new String(stored.getFirst(), java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("ya29.test-access");

        UUID accountId = addChannel(connected);

        // A manual sync while the initial backfill is queued is rejected as a duplicate.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("sync-already-running"));

        assertThat(syncWorker.runOnce()).isEqualTo(1);

        String jobId = jdbcTemplate.queryForObject("SELECT id::text FROM sync_jobs WHERE platform_account_id = ?",
                String.class, accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/sync-jobs/{id}", jobId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.job.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.job.jobType").value("BACKFILL"))
                .andExpect(jsonPath("$.logs[*].event", hasItem("API_CALL")));
        List<String> endpoints = jdbcTemplate.queryForList("SELECT endpoint FROM sync_logs WHERE endpoint IS NOT NULL", String.class);
        assertThat(endpoints).isNotEmpty().allSatisfy(e -> assertThat(e).doesNotContain("key=").doesNotContain("ya29"));

        // Daily analytics stored once per day even though every 180-day chunk returned the same rows.
        Integer viewRows = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.views' AND m.platform_account_id = ?""", Integer.class, accountId);
        assertThat(viewRows).isEqualTo(3);
        // The channel metrics are asked for in small groups (a response ends at the last day for which every requested
        // metric is processed, so a slow metric must not hold back the others).
        for (String group : List.of("views,estimatedMinutesWatched,averageViewDuration,averageViewPercentage",
                "subscribersGained,subscribersLost", "likes,dislikes,comments,shares",
                "videosAddedToPlaylists,videosRemovedFromPlaylists", "engagedViews")) {
            WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                    .withQueryParam("metrics", equalTo(group)));
        }
        // The newest chunk (it reaches the last 14 days) asks for each metric on its own, up to the newest date anywhere.
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("averageViewPercentage"))
                .withQueryParam("endDate", equalTo(lastAsked().toString())));
        // History starts at the channel's creation day, not at the 2005 limit of the policy window.
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(LocalDate.now(PT).minusYears(2).toString())));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo("2005-02-14")));
        // Watch time per traffic source and card metrics are stored per day beside the views.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.watch_time_by_traffic_source' AND m.platform_account_id = ? AND m.dimension_value = 'YT_SEARCH'""",
                Integer.class, accountId)).isEqualTo(240);
        assertThat(jdbcTemplate.queryForList("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.card_clicks' AND m.platform_account_id = ? ORDER BY m.period_start""",
                Integer.class, accountId)).containsExactly(12, 9);
        // Percentages from the API are stored as fractions (47.25 % → 0.4725).
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.average_view_percentage' AND m.platform_account_id = ? AND m.period_start = ?""",
                java.math.BigDecimal.class, accountId, yesterday)).isEqualByComparingTo("0.4725");

        // Impressions: a report job was created, and each day's channel total is the sum of YouTube's per-video rows.
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo(REPORTING + "/jobs"))
                .withRequestBody(containing("\"reportTypeId\":\"channel_reach_basic_a1\"")));
        assertThat(jdbcTemplate.queryForList("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.impressions' AND m.platform_account_id = ? ORDER BY m.period_start""",
                Integer.class, accountId)).containsExactly(1500, 1600);
        assertThat(syncState(accountId))
                .containsEntry("youtube.reach.jobId", "job-reach-1")
                .containsEntry("youtube.reach.createdAfter", newerReportCreated)
                .containsEntry("sync.backfillVersion", "3");

        String from = yesterday.minusDays(6).toString();
        String to = yesterday.toString();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to).param("metrics", "youtube.views").param("granularity", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metricCode").value("youtube.views"))
                .andExpect(jsonPath("$.items[0].points.length()").value(7))
                .andExpect(jsonPath("$.items[0].points[6].value").value(140))
                .andExpect(jsonPath("$.items[0].points[0].value").value(nullValue()));
        // Quarterly grouping: calendar quarters clipped to the range; the daily values add up per quarter.
        String quarterly = mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId)
                        .header("Authorization", bearer).param("from", from).param("to", to)
                        .param("metrics", "youtube.views").param("granularity", "QUARTER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].granularity").value("QUARTER"))
                .andReturn().getResponse().getContentAsString();
        List<Number> quarterValues = JsonPath.read(quarterly, "$.items[0].points[?(@.value != null)].value");
        assertThat(quarterValues.stream().mapToDouble(Number::doubleValue).sum()).isEqualTo(360.0);

        // YouTube policy: the total comes from the API for the exact range and change values are suppressed.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD")
                        .param("metrics", "youtube.views"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].current.value").value(999))
                .andExpect(jsonPath("$.items[0].absoluteChange").value(nullValue()))
                .andExpect(jsonPath("$.items[0].percentChange").value(nullValue()))
                .andExpect(jsonPath("$.items[0].changeSuppressedReason", containsString("YouTube policy")))
                .andExpect(jsonPath("$.items[0].current.flags", hasItem("DERIVED_VALUE_SUPPRESSED")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("YOUTUBE"))
                .andExpect(jsonPath("$.platforms[0].accountCount").value(1));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.views'].value").exists())
                .andExpect(jsonPath("$.items[0].title").value("Second video"))
                // Per-video analytics for the period (daily values summed) and as YouTube reports them for the lifetime.
                .andExpect(jsonPath("$.items[1].contentType").value("VIDEO"))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_views'].value").value(50.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_watch_time'].value").value(150.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_subscribers_gained'].value").value(2.0))
                // Engagement in the period from YouTube Analytics (daily values summed; an unlike counts as -1).
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_likes'].value").value(7.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_comments'].value").value(3.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_shares'].value").value(1.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_subscribers_lost'].value").value(1.0))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.period_likes'].value").value(-1.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.lifetime_watch_time'].value").value(5000.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.average_view_duration'].value").value(120.0))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.average_view_percentage'].value").value(0.455))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.period_impressions'].value").value(2200.0))
                // Click-through rate of the latest reported day, as a fraction (the file wrote 5.0 %).
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.impressions_ctr'].value").value(0.05))
                .andExpect(jsonPath("$.items[1].metrics['youtube.video.impressions_ctr'].asOf").value(yesterday.toString()))
                // Mostly watched as a Short; a day without subscribers reads as zero, not as "not recorded".
                .andExpect(jsonPath("$.items[0].contentType").value("SHORT"))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.period_views'].value").value(15.0))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.period_subscribers_gained'].value").value(0))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.lifetime_watch_time'].value").value(0.0))
                .andExpect(jsonPath("$.items[0].metrics['youtube.video.average_view_duration']").doesNotExist());
        // The deleted video in the report did not become a content item.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM content_items WHERE external_content_id = 'vidDELETED00'",
                Integer.class)).isZero();
        // Shorts filter now finds the Short.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to).param("contentType", "SHORT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Second video"));

        // Sorted by the latest recorded view count, with the item's recorded view snapshots as its trend.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("sort", "VIEWS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("First video"))
                .andExpect(jsonPath("$.items[0].primaryMetricCode").value("youtube.video.views"))
                .andExpect(jsonPath("$.items[0].trend.length()").value(1))
                .andExpect(jsonPath("$.items[0].trend[0].value").value(1500))
                .andExpect(jsonPath("$.items[1].title").value("Second video"));
        // Title search is case-insensitive; wildcard characters are matched literally.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("q", "SECOND"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].title").value("Second video"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("q", "%").param("sort", "VIEWS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(0));

        // Audience: views by country (top first, named), by device, and viewer share by age and gender.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.breakdowns[0].key").value("country"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].key").value("US"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].label").value("United States"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].value").value(300))
                .andExpect(jsonPath("$.breakdowns[0].rows[1].label").value("Cambodia"))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='city')].rows[0].label", hasItem("Phnom Penh")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='device')].rows[0].label", hasItem("Mobile")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='operating_system')].rows[0].label", hasItem("Android")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='operating_system')].rows[1].label", hasItem("iOS")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='traffic_source')].rows[0].label", hasItem("YouTube search")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='traffic_source')].rows[0].value", hasItem(260)))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='traffic_source')].rows[2].label", hasItem("Some new source")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='content_type')].rows[0].label", hasItem("Videos")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='content_type')].rows[1].label", hasItem("Shorts")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='playback_location')].rows[0].label", hasItem("YouTube watch page")))
                // YouTube failed the subscribed-status query: that breakdown is left out, the others still show.
                .andExpect(jsonPath("$.breakdowns[?(@.key=='subscribed_status')]").isEmpty())
                .andExpect(jsonPath("$.breakdowns[?(@.key=='age_gender')].unit", hasItem("PERCENT")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='age_gender')].rows[0].label", hasItem("18\u201324 \u00b7 Female")))
                .andExpect(jsonPath("$.breakdowns[?(@.key=='age_gender')].rows[0].value", hasItem(41.5)));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports"))
                .withQueryParam("dimensions", equalTo("ageGroup,gender"))
                .withQueryParam("metrics", equalTo("viewerPercentage"))
                .withQueryParam("startDate", equalTo(from))
                .withQueryParam("endDate", equalTo(to)));

        // Recent activity: the connection, the added channel and the finished import, newest first.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/activity").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].type").value("SYNC_SUCCEEDED"))
                .andExpect(jsonPath("$.items[0].title", containsString("History import")))
                .andExpect(jsonPath("$.items[*].type", hasItem("ACCOUNT_ADDED")))
                .andExpect(jsonPath("$.items[*].type", hasItem("ACCOUNT_CONNECTED")))
                .andExpect(jsonPath("$.items[?(@.type=='ACCOUNT_ADDED')].accountId", hasItem(accountId.toString())));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.platform=='YOUTUBE')].health", hasItem("HEALTHY")))
                .andExpect(jsonPath("$.items[?(@.platform=='YOUTUBE')].accountCount", hasItem(1)));

        // Another user cannot see this account (reported as not found).
        Session other = registerAndLogin();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", other.bearer()))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", other.bearer())
                        .param("from", from).param("to", to))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId).header("Authorization", other.bearer())
                        .param("from", from).param("to", to))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/activity").header("Authorization", other.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.accountId=='" + accountId + "')]").isEmpty())
                .andExpect(jsonPath("$.items[?(@.type=='SYNC_SUCCEEDED')]").isEmpty());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/content").header("Authorization", other.bearer())
                        .param("from", from).param("to", to).param("sort", "VIEWS"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(0));
    }

    @Test
    void disconnectRevokesTokensAndPurgesAuthorizedYouTubeData() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();
        Integer before = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM account_metrics WHERE platform_account_id = ? AND access_basis = 'AUTHORIZED'",
                Integer.class, accountId);
        assertThat(before).isPositive();

        mockMvc.perform(delete("/api/platform-connections/{id}", connected.connectionId())
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isNoContent());

        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/revoke")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("NEEDS_REAUTH");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM account_metrics WHERE platform_account_id = ? AND access_basis = 'AUTHORIZED'",
                Integer.class, accountId)).isZero();
        // The report job and watermark are forgotten too, so reconnecting reads the reports again.
        assertThat(syncState(accountId)).isEmpty();
    }

    @Test
    void laterSyncsReuseTheReportJobAskForNewReportsOnlyAndOlderChannelsAreBackfilledOnce() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        assertThat(syncState(accountId)).containsEntry("youtube.reach.jobId", "job-reach-1");

        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobType").value("ACCOUNT_METRICS"));
        syncWorker.runOnce();
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo(REPORTING + "/jobs")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(REPORTING + "/jobs")));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports"))
                .withQueryParam("createdAfter", equalTo(newerReportCreated)));

        // A channel whose last backfill predates per-video analytics (no recorded version) is backfilled once more.
        jdbcTemplate.update("DELETE FROM platform_account_sync_state WHERE platform_account_id = ? AND state_key = ?",
                accountId, "sync.backfillVersion");
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobType").value("BACKFILL"));
        syncWorker.runOnce();
        assertThat(syncState(accountId)).containsEntry("sync.backfillVersion", "3");
    }

    @Test
    void aChannelTheSignInManagesIsFoundByItsAddressAndAddedInOneStep() throws Exception {
        String otherId = "UCcccccccccccccccccccccc";
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("forHandle", equalTo("@othertv"))
                .willReturn(okJson(channelJson(otherId, "Other TV", "@othertv", "50000", "9000000", "900"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("forHandle", equalTo("@nobodyhere"))
                .willReturn(okJson("{\"items\":[]}")));
        // YouTube Analytics refuses a channel the Google account has no access to.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("ids", equalTo("channel==" + otherId))
                .willReturn(aResponse().withStatus(403).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":403,\"message\":\"Forbidden\",\"errors\":[{\"reason\":\"forbidden\"}]}}")));
        Connected connected = connect();
        String bearer = connected.session().bearer();
        String lookup = "/api/platform-connections/{id}/accounts/lookup";

        // Nothing tracked beforehand: the channel's address is enough (handle URL, older /c/ address).
        for (String address : List.of("https://www.youtube.com/@publicchannel/videos", "https://www.youtube.com/c/publicchannel")) {
            mockMvc.perform(MockMvcRequestBuilders.get(lookup, connected.connectionId()).header("Authorization", bearer)
                            .param("channel", address))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.externalAccountId").value(PUBLIC_CHANNEL_ID))
                    .andExpect(jsonPath("$.availablePermissions", hasItem("channel-manager")))
                    .andExpect(jsonPath("$.alreadyAdded").value(false));
        }
        // A channel this Google account cannot read, and an address that matches no channel.
        mockMvc.perform(MockMvcRequestBuilders.get(lookup, connected.connectionId()).header("Authorization", bearer)
                        .param("channel", "@othertv"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("channel-not-accessible"))
                .andExpect(jsonPath("$.detail", containsString("YouTube Studio")));
        mockMvc.perform(MockMvcRequestBuilders.get(lookup, connected.connectionId()).header("Authorization", bearer)
                        .param("channel", "@nobodyhere"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("channel-not-found"));

        // Adding it: full YouTube Analytics through this sign-in, history import queued.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connected.connectionId())
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PUBLIC_CHANNEL_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"));
        Map<String, Object> added = jdbcTemplate.queryForMap("""
                SELECT access_mode, connection_id::text AS connection_id, available_permissions::text AS permissions
                FROM platform_accounts WHERE external_account_id = ? AND removed_at IS NULL""", PUBLIC_CHANNEL_ID);
        assertThat(added.get("access_mode")).isEqualTo("AUTHORIZED");
        assertThat(added.get("connection_id")).isEqualTo(connected.connectionId().toString());
        assertThat((String) added.get("permissions")).contains("channel-manager");
        mockMvc.perform(MockMvcRequestBuilders.get(lookup, connected.connectionId()).header("Authorization", bearer)
                        .param("channel", "@publicchannel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyAdded").value(true));
    }

    @Test
    void channelsTheSignInManagesAreOfferedAndUpgradedFromPublicToFullAnalytics() throws Exception {
        String otherId = "UCcccccccccccccccccccccc";
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("forHandle", equalTo("@othertv"))
                .willReturn(okJson(channelJson(otherId, "Other TV", "@othertv", "50000", "9000000", "900"))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("id", equalTo(otherId))
                .willReturn(okJson(channelJson(otherId, "Other TV", "@othertv", "50000", "9000000", "900"))));
        // YouTube Analytics refuses a channel the Google account has no access to.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("ids", equalTo("channel==" + otherId))
                .willReturn(aResponse().withStatus(403).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":403,\"message\":\"Forbidden\",\"errors\":[{\"reason\":\"forbidden\"}]}}")));
        Connected connected = connect();
        String bearer = connected.session().bearer();
        String publicId = null;
        for (String handle : List.of("@publicchannel", "@othertv")) {
            MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                            .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"" + handle + "\"}"))
                    .andExpect(status().isCreated()).andReturn();
            if (publicId == null) {
                publicId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
            }
        }
        syncWorker.runOnce();

        // Google lists only the owned channel; the publicly tracked channel this sign-in can read is offered as managed.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connected.connectionId())
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].externalAccountId").value(CHANNEL_ID))
                .andExpect(jsonPath("$.items[1].externalAccountId").value(PUBLIC_CHANNEL_ID))
                .andExpect(jsonPath("$.items[1].availablePermissions", hasItem("channel-manager")))
                .andExpect(jsonPath("$.items[1].alreadyAdded").value(false))
                .andExpect(jsonPath("$.items[1].accountId").value(publicId));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connected.connectionId())
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PUBLIC_CHANNEL_ID + "\",\"" + otherId + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[?(@.externalAccountId=='" + PUBLIC_CHANNEL_ID + "')].outcome", hasItem("RELINKED")))
                .andExpect(jsonPath("$.results[?(@.externalAccountId=='" + PUBLIC_CHANNEL_ID + "')].accountId", hasItem(publicId)))
                .andExpect(jsonPath("$.results[?(@.externalAccountId=='" + otherId + "')].outcome", hasItem("NOT_FOUND")));
        Map<String, Object> upgraded = jdbcTemplate.queryForMap(
                "SELECT access_mode, connection_id::text AS connection_id FROM platform_accounts WHERE id = ?::uuid", publicId);
        assertThat(upgraded.get("access_mode")).isEqualTo("AUTHORIZED");
        assertThat(upgraded.get("connection_id")).isEqualTo(connected.connectionId().toString());

        WIREMOCK.resetRequests();
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT job_type || ' ' || status FROM sync_jobs WHERE platform_account_id = ?::uuid
                ORDER BY created_at DESC LIMIT 1""", String.class, publicId)).isEqualTo("BACKFILL SUCCEEDED");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports"))
                .withQueryParam("ids", equalTo("channel==" + PUBLIC_CHANNEL_ID)).withQueryParam("dimensions", equalTo("day,video")));
        // Impressions are only available for the sign-in's own channel: no report job for a managed one.
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(REPORTING + "/jobs")));
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo(REPORTING + "/jobs")));
        assertThat(syncState(UUID.fromString(publicId))).containsEntry("sync.backfillVersion", "3")
                .doesNotContainKey("youtube.reach.jobId");
    }

    @Test
    void syncsReachTodayRecordTheLatestPublishedDayAndHourlyRunsSkipTheVideoLists() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();
        LocalDate today = LocalDate.now(PT);
        // Daily analytics are asked for up to today in Pacific Time (decision #66); YouTube returned up to yesterday.
        assertThat(jdbcTemplate.queryForMap("SELECT range_end, reported_to FROM sync_jobs WHERE platform_account_id = ?",
                accountId))
                .containsEntry("range_end", java.sql.Date.valueOf(lastAsked()))
                .containsEntry("reported_to", java.sql.Date.valueOf(yesterday));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.dataAvailableThrough").value(yesterday.toString()));

        // Live counters: each sync records the snapshot values with their time, for the hourly charts.
        String window = Instant.now().minus(1, ChronoUnit.HOURS) + "";
        String windowEnd = Instant.now().plus(1, ChronoUnit.HOURS) + "";
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/live-counters", accountId)
                        .header("Authorization", connected.session().bearer()).param("from", window).param("to", windowEnd))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.series[0].metricCode").value("youtube.channel.subscribers"))
                .andExpect(jsonPath("$.series[0].points[0].value").value(1230.0))
                .andExpect(jsonPath("$.series[?(@.metricCode=='youtube.channel.total_views')].points[0].value", hasItem(500000.0)));
        // Windows longer than eight days are refused; other users cannot read the counters.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/live-counters", accountId)
                        .header("Authorization", connected.session().bearer())
                        .param("from", Instant.now().minus(9, ChronoUnit.DAYS).toString()).param("to", windowEnd))
                .andExpect(status().isBadRequest());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/live-counters", accountId)
                        .header("Authorization", registerAndLogin().bearer()).param("from", window).param("to", windowEnd))
                .andExpect(status().isNotFound());

        // A scheduled analytics run (every 6 hours while YouTube is on schedule) leaves the video list to the 6-hourly
        // content run.
        jdbcTemplate.update("UPDATE platform_accounts SET last_sync_at = now() - interval '7 hours' WHERE id = ?", accountId);
        WIREMOCK.resetRequests();
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(1);
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT job_type || ' ' || trigger || ' ' || status FROM sync_jobs "
                + "WHERE platform_account_id = ? ORDER BY created_at DESC LIMIT 1", String.class, accountId))
                .isEqualTo("ACCOUNT_METRICS SCHEDULED SUCCEEDED");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(today.minusDays(6).toString()))
                .withQueryParam("endDate", equalTo(lastAsked().toString())));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/youtube/v3/playlistItems")));
        // Impressions report files are looked for on every run, also when the per-video step waits for its 6 hours.
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("video")));

        // Once the content analytics are older than the refresh interval, the scheduled run reads the per-video
        // analytics of the stored videos again; the video lists stay with the statistics track.
        jdbcTemplate.update("UPDATE platform_account_sync_state SET state_value = ? WHERE platform_account_id = ? "
                + "AND state_key = ?", Instant.now().minus(7, ChronoUnit.HOURS).toString(), accountId,
                "sync.contentRefreshedAt");
        jdbcTemplate.update("UPDATE platform_accounts SET last_sync_at = now() - interval '7 hours' WHERE id = ?", accountId);
        WIREMOCK.resetRequests();
        syncPlanner.planAccountSyncs();
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("video"))
                .withQueryParam("filters", equalTo("video==vid00000001,vid00000002")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/youtube/v3/playlistItems")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/youtube/v3/videos")));
    }

    @Test
    void syncStatusTellsHowCurrentTheDataIs() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        LocalDate today = LocalDate.now(PT);

        // Before the first run the history import is queued: the numbers are not complete yet.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.state").value("IMPORTING"))
                .andExpect(jsonPath("$.syncStatus.activeJob.jobType").value("BACKFILL"));

        syncWorker.runOnce();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("UP_TO_DATE"))
                .andExpect(jsonPath("$.syncStatus.latestReportingDate").value(yesterday.toString()))
                // How late YouTube publishes is measured from arrivals; a history import tells nothing yet.
                .andExpect(jsonPath("$.syncStatus.expectedReportingDate").value(nullValue()))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("still being measured")))
                .andExpect(jsonPath("$.syncStatus.categories[*].key", contains("channel_daily", "traffic", "cards",
                        "video_daily", "impressions")))
                .andExpect(jsonPath("$.syncStatus.categories[0].state").value("CURRENT"))
                .andExpect(jsonPath("$.syncStatus.categories[0].latestAvailableDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.syncStatus.categories[0].lastRequestedTo").value(lastAsked().toString()))
                .andExpect(jsonPath("$.syncStatus.categories[0].pendingFrom").value(today.toString()))
                .andExpect(jsonPath("$.syncStatus.categories[0].typicalLagHours").value(nullValue()))
                .andExpect(jsonPath("$.syncStatus.categories[1].latestAvailableDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.syncStatus.categories[2].latestAvailableDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.syncStatus.categories[3].state").value("CURRENT"))
                .andExpect(jsonPath("$.syncStatus.nextScheduledSyncAt").exists())
                .andExpect(jsonPath("$.syncStatus.activeJob").value(nullValue()))
                // Current statistics and daily analytics are reported separately.
                .andExpect(jsonPath("$.syncStatus.statistics.lastRetrievedAt").exists())
                .andExpect(jsonPath("$.syncStatus.statistics.separate").value(true))
                .andExpect(jsonPath("$.syncStatus.statistics.error").value(nullValue()))
                .andExpect(jsonPath("$.syncStatus.statistics.nextSyncAt").exists())
                .andExpect(jsonPath("$.syncStatus.analytics.lastCheckedAt").exists())
                .andExpect(jsonPath("$.syncStatus.analytics.latestAvailableDate").value(yesterday.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.latestStoredDate").value(yesterday.toString()))
                // Today (Pacific Time) is asked for and stays pending until YouTube releases it; it is not due yet.
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(today.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingTo").value(lastAsked().toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.reportingTimezone").value("America/Los_Angeles"));

        // YouTube publishing later than it has been (a 30-hour delay measured on 6 days; ten days missing now).
        jdbcTemplate.update("UPDATE platform_accounts SET data_available_through = ? WHERE id = ?", today.minusDays(10), accountId);
        jdbcTemplate.update("UPDATE account_data_availability SET latest_available_date = ?, typical_lag_minutes = 1800, "
                + "lag_samples = 6 WHERE platform_account_id = ? AND category = 'channel_daily'", today.minusDays(10), accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("DATA_DELAYED"))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("only")));
        // The dashboard itself behind (no statistics refresh for hours).
        jdbcTemplate.update("UPDATE platform_accounts SET data_available_through = ?, last_successful_sync_at = now() - interval '5 hours', "
                + "statistics_synced_at = now() - interval '5 hours' WHERE id = ?", yesterday, accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("DATA_DELAYED"))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("not synced")));
        jdbcTemplate.update("UPDATE platform_accounts SET status = 'SYNC_FAILING', last_successful_sync_at = now() WHERE id = ?", accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("SYNC_FAILED"));
        jdbcTemplate.update("UPDATE platform_accounts SET status = 'NEEDS_REAUTH' WHERE id = ?", accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("AUTHORIZATION_EXPIRED"));
    }

    @Test
    void totalsCachedBeforeASyncAreNotServedAfterIt() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        String from = yesterday.minusDays(6).toString();
        String to = yesterday.toString();
        var comparison = MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                .param("from", from).param("to", to).param("metrics", "youtube.views").param("compare", "NONE");
        mockMvc.perform(comparison).andExpect(jsonPath("$.items[0].current.value").value(999));

        // YouTube's total changes (a newly published day); the cached total stays until the next sync…
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", absent())
                .willReturn(okJson("{\"columnHeaders\":[{\"name\":\"views\"}],\"rows\":[[1234]]}")));
        mockMvc.perform(comparison).andExpect(jsonPath("$.items[0].current.value").value(999));

        // …and a successful sync makes it stale at once.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        mockMvc.perform(comparison).andExpect(jsonPath("$.items[0].current.value").value(1234));
    }

    /** YouTube Analytics has published these days (views per day); the other daily metrics follow from them. */
    void stubPublishedDays(Map<LocalDate, Integer> views) {
        StringBuilder daily = new StringBuilder();
        StringBuilder traffic = new StringBuilder();
        new java.util.TreeMap<>(views).forEach((day, value) -> {
            daily.append(daily.isEmpty() ? "" : ",").append("[\"%s\",%d,%d,%d,95,44.5,5,1,10,2,1]"
                    .formatted(day, value, value - 20, value * 3));
            traffic.append(traffic.isEmpty() ? "" : ",").append("[\"%s\",\"YT_SEARCH\",%d]".formatted(day, value));
        });
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"views"},{"name":"engagedViews"},{"name":"estimatedMinutesWatched"},
                          {"name":"averageViewDuration"},{"name":"averageViewPercentage"},{"name":"subscribersGained"},
                          {"name":"subscribersLost"},{"name":"likes"},{"name":"comments"},{"name":"shares"}],
                         "rows":[%s]}""".formatted(daily))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1)
                .withQueryParam("dimensions", equalTo("day,insightTrafficSourceType"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"insightTrafficSourceType"},{"name":"views"}],
                         "rows":[%s]}""".formatted(traffic))));
        // No impression reports yet, so only YouTube Analytics decides the newest stored day.
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")).atPriority(1)
                .willReturn(okJson("{\"reports\":[]}")));
    }

    Integer storedViewDays(UUID accountId) {
        return jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.views' AND m.platform_account_id = ?""", Integer.class, accountId);
    }

    java.math.BigDecimal storedViews(UUID accountId, LocalDate day) {
        return jdbcTemplate.queryForObject("""
                SELECT m.value FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.views' AND m.platform_account_id = ? AND m.period_start = ?""",
                java.math.BigDecimal.class, accountId, day);
    }

    /**
     * The 16 November scenario, relative to today (T): current statistics can be read today, YouTube has published
     * daily analytics up to T-3. T-2 to T are pending (nothing stored for them, not even zero), every later analytics
     * run asks for them again, a day YouTube publishes later is stored, and a day it revises replaces the stored value
     * without a duplicate.
     */
    @Test
    void daysYouTubeHasNotPublishedArePendingAndAskedForAgainUntilTheyArrive() throws Exception {
        LocalDate today = LocalDate.now(PT);
        LocalDate t4 = today.minusDays(4);
        LocalDate t3 = today.minusDays(3);
        LocalDate t2 = today.minusDays(2);
        stubPublishedDays(Map.of(t4, 90, t3, 100));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();

        // 1. Statistics retrieved now; daily analytics through T-3; T-2 to T waiting for YouTube.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.state").value("UP_TO_DATE"))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("added automatically")))
                .andExpect(jsonPath("$.syncStatus.statistics.lastRetrievedAt").exists())
                .andExpect(jsonPath("$.syncStatus.analytics.latestAvailableDate").value(t3.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.latestStoredDate").value(t3.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(t2.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingTo").value(lastAsked().toString()))
                .andExpect(jsonPath("$.syncStatus.categories[0].state").value("WAITING"))
                .andExpect(jsonPath("$.syncStatus.categories[0].pendingFrom").value(t2.toString()));
        assertThat(jdbcTemplate.queryForMap("SELECT latest_reported_date, pending_reporting_from, pending_reporting_to, "
                + "analytics_synced_at IS NOT NULL AS analytics, statistics_synced_at IS NOT NULL AS statistics "
                + "FROM platform_accounts WHERE id = ?", accountId))
                .containsEntry("latest_reported_date", java.sql.Date.valueOf(t3))
                .containsEntry("pending_reporting_from", java.sql.Date.valueOf(t2))
                .containsEntry("pending_reporting_to", java.sql.Date.valueOf(lastAsked()))
                .containsEntry("analytics", true)
                .containsEntry("statistics", true);
        // Nothing is stored for the pending days, and the chart shows them as missing, not as zero.
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ? "
                + "AND period_type = 'DAY' AND period_start > ?", Integer.class, accountId, t3)).isZero();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId).header("Authorization", bearer)
                        .param("from", today.minusDays(6).toString()).param("to", today.toString())
                        .param("metrics", "youtube.views").param("granularity", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].points[3].value").value(100))
                .andExpect(jsonPath("$.items[0].points[4].value").value(nullValue()))
                .andExpect(jsonPath("$.items[0].points[5].value").value(nullValue()))
                .andExpect(jsonPath("$.items[0].points[6].value").value(nullValue()));

        // 2. How late YouTube publishes is still being learned and days are pending, so analytics are asked for again
        //    after an hour (not six). YouTube has now published T-2 and revised T-3. The run asks for the last 7 days
        //    up to today (the revision window, today included).
        stubPublishedDays(Map.of(t4, 90, t3, 105, t2, 120));
        jdbcTemplate.update("UPDATE platform_accounts SET last_sync_at = now() - interval '61 minutes' WHERE id = ?", accountId);
        WIREMOCK.resetRequests();
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(1);
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(today.minusDays(6).toString()))
                .withQueryParam("endDate", equalTo(lastAsked().toString())));
        assertThat(storedViewDays(accountId)).isEqualTo(3);
        assertThat(storedViews(accountId, t3)).isEqualByComparingTo("105");
        assertThat(storedViews(accountId, t2)).isEqualByComparingTo("120");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.analytics.latestStoredDate").value(t2.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(today.minusDays(1).toString()))
                .andExpect(jsonPath("$.account.dataAvailableThrough").value(t2.toString()));
        List<String> messages = jdbcTemplate.queryForList("SELECT l.message FROM sync_logs l JOIN sync_jobs j "
                + "ON j.id = l.sync_job_id WHERE j.platform_account_id = ? AND l.event = 'ANALYTICS_SYNCED' "
                + "ORDER BY l.occurred_at DESC, l.id DESC LIMIT 1", String.class, accountId);
        assertThat(messages.getFirst()).contains("up to " + t2).contains("Not released by the platform yet: " + today.minusDays(1));

        // 3. A late YouTube leaves no hole: a run asks again from the day after the newest stored one, even when that
        //    is older than the revision window.
        jdbcTemplate.update("UPDATE platform_accounts SET data_available_through = ? WHERE id = ?", today.minusDays(10), accountId);
        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(today.minusDays(9).toString())));
        assertThat(storedViewDays(accountId)).isEqualTo(3);

        // 4. The analytics just ran, so they are not due (hourly while the delay is still being learned), while the
        //    current statistics are refreshed every 30 minutes with one Data API request and no YouTube Analytics request.
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).atPriority(1).withQueryParam("id", equalTo(CHANNEL_ID))
                .willReturn(okJson(channelJson(CHANNEL_ID, "Owner Channel Renamed", "@ownerchannel", "1300", "510000", "43"))));
        jdbcTemplate.update("UPDATE platform_accounts SET statistics_attempted_at = now() - interval '31 minutes' WHERE id = ?",
                accountId);
        WIREMOCK.resetRequests();
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT job_type FROM sync_jobs WHERE platform_account_id = ? "
                + "AND status = 'QUEUED'", String.class, accountId)).isEqualTo("CHANNEL_STATISTICS");
        syncWorker.runOnce();
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/youtube/v3/channels")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.account.displayName").value("Owner Channel Renamed"))
                .andExpect(jsonPath("$.syncStatus.analytics.latestStoredDate").value(t2.toString()));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.channel.subscribers' AND m.platform_account_id = ? AND m.period_start = ?""",
                Integer.class, accountId, today)).isEqualTo(1300);
        // Nothing else was due, and the account never had two jobs at once.
        assertThat(syncPlanner.planAccountSyncs()).isZero();
        assertThat(storedViewDays(accountId)).isEqualTo(3);
    }

    /** Daily rows for one metric (YouTube's answer to a single-metric request). */
    static String singleMetricJson(String metric, Map<LocalDate, Number> values) {
        StringBuilder rows = new StringBuilder();
        new java.util.TreeMap<>(values).forEach((day, value) ->
                rows.append(rows.isEmpty() ? "" : ",").append("[\"").append(day).append("\",").append(value).append("]"));
        return "{\"columnHeaders\":[{\"name\":\"day\"},{\"name\":\"" + metric + "\"}],\"rows\":[" + rows + "]}";
    }

    /**
     * Google: a response ends at the last day for which ALL its metrics are released. For the newest days each metric
     * is therefore asked for on its own (decision #67): views already released for yesterday are stored at once, while
     * average viewed % (released a day later) keeps its own newest day and is asked for again. The sync log lists the
     * newest day per metric, as YouTube returned it.
     */
    @Test
    void eachMetricGetsYouTubesNewestDayBecauseRecentDaysAreAskedForPerMetric() throws Exception {
        LocalDate today = LocalDate.now(PT);
        LocalDate before = yesterday.minusDays(1);
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("views"))
                .willReturn(okJson(singleMetricJson("views", Map.of(before, 100, yesterday, 120)))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("averageViewPercentage"))
                .willReturn(okJson(singleMetricJson("averageViewPercentage", Map.of(before, 44.5)))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("engagedViews"))
                .willReturn(okJson(singleMetricJson("engagedViews", Map.of(before, 80)))));
        // Older 180-day chunks of the import still use the groups (WireMock answers them without recent days).
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("metrics", equalTo("views,estimatedMinutesWatched,averageViewDuration,averageViewPercentage"))
                .willReturn(okJson(singleMetricJson("views", Map.of()))));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();

        // The recent part of the import asked for every metric separately, up to the newest date anywhere.
        for (String metric : List.of("views", "estimatedMinutesWatched", "averageViewDuration", "averageViewPercentage",
                "subscribersGained", "subscribersLost", "likes", "dislikes", "comments", "shares",
                "videosAddedToPlaylists", "videosRemovedFromPlaylists", "engagedViews")) {
            WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                    .withQueryParam("metrics", equalTo(metric)).withQueryParam("endDate", equalTo(lastAsked().toString())));
        }
        assertThat(storedViews(accountId, yesterday)).isEqualByComparingTo("120");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT max(m.period_start) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.average_view_percentage' AND m.platform_account_id = ?""", LocalDate.class,
                accountId)).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT max(m.period_start) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.engaged_views' AND m.platform_account_id = ?""", LocalDate.class, accountId))
                .isEqualTo(before);
        // The account counts yesterday as released; the slower metrics are asked for again (revision window).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(jsonPath("$.account.dataAvailableThrough").value(yesterday.toString()))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.engaged_views')].latestDate",
                        hasItem(before.toString())))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].latestDate",
                        hasItem(yesterday.toString())))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(today.toString()));
        String message = jdbcTemplate.queryForObject("SELECT l.message FROM sync_logs l JOIN sync_jobs j ON j.id = "
                + "l.sync_job_id WHERE j.platform_account_id = ? AND l.event = 'ANALYTICS_SYNCED'", String.class, accountId);
        assertThat(message).contains("Newest day per metric: " + yesterday + ": ").contains("views")
                .contains(before + ": ").contains("average_view_percentage").contains("engaged_views");
    }

    @Test
    void howLateYouTubePublishesIsMeasuredAndDrivesTheStatusAndTheSchedule() throws Exception {
        LocalDate today = LocalDate.now(PT);
        Map<LocalDate, Integer> published = new java.util.HashMap<>();
        for (int back = 3; back <= 9; back++) {
            published.put(today.minusDays(back), 100 + back);
        }
        stubPublishedDays(published);
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();

        // Each day arrived 30 hours after it ended (Pacific Time), in its own run: the history of a regular account.
        jdbcTemplate.update("""
                UPDATE account_metrics SET first_collected_at =
                    ((period_start + 1)::timestamp AT TIME ZONE 'America/Los_Angeles') + interval '30 hours'
                WHERE platform_account_id = ? AND period_type = 'DAY'""", accountId);
        // The next run measures the delay (every check recomputes it from the stored arrivals).
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        LocalDate expected = DataAvailabilityService.expectedDay(Instant.now(), java.time.Duration.ofHours(30), PT);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.categories[0].typicalLagHours").value(30.0))
                .andExpect(jsonPath("$.syncStatus.categories[0].lagSamples").value(6))
                .andExpect(jsonPath("$.syncStatus.categories[0].expectedDate").value(expected.toString()))
                .andExpect(jsonPath("$.syncStatus.expectedReportingDate").value(expected.toString()));

        // On time by that delay: the analytics keep their 6-hour interval (no hourly check after 61 minutes).
        LocalDate onTime = DataAvailabilityService.expectedDay(Instant.now().plus(java.time.Duration.ofHours(6)),
                java.time.Duration.ofHours(30), PT);
        jdbcTemplate.update("UPDATE platform_accounts SET data_available_through = ?, last_sync_at = now() - interval "
                + "'61 minutes' WHERE id = ?", onTime, accountId);
        assertThat(syncPlanner.planAccountSyncs()).isZero();

        // Ten days behind although YouTube has been publishing a day 30 hours after it ends: delayed, checked hourly.
        jdbcTemplate.update("UPDATE platform_accounts SET data_available_through = ? WHERE id = ?", today.minusDays(10),
                accountId);
        jdbcTemplate.update("UPDATE account_data_availability SET latest_available_date = ? WHERE platform_account_id = ? "
                + "AND category = 'channel_daily'", today.minusDays(10), accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("DATA_DELAYED"))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("about 30 hours after it ends")))
                .andExpect(jsonPath("$.syncStatus.categories[0].state").value("DELAYED"));
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(1);
    }

    /** Requested and returned days of the account's newest analytics job. */
    Map<String, Object> lastAnalyticsJob(UUID accountId) {
        return jdbcTemplate.queryForMap("SELECT job_type, status, range_start, range_end, reported_from, reported_to "
                + "FROM sync_jobs WHERE platform_account_id = ? AND sync_track = 'ANALYTICS' ORDER BY created_at DESC "
                + "LIMIT 1", accountId);
    }

    Integer storedRows(UUID accountId, String metric, LocalDate day) {
        return jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = ? AND m.platform_account_id = ? AND m.period_start = ?""", Integer.class, metric,
                accountId, day);
    }

    /**
     * Runs ask up to the newest date anywhere, which has not begun in Los Angeles for most of the day. Should YouTube
     * refuse such an end date, each request is repeated up to YouTube's today and later requests end there at once;
     * the sync succeeds and nothing is lost. (Google documents no such restriction; this guards against it.)
     */
    @Test
    void aDayYouTubeHasNotBegunIsAskedForAndARefusalFallsBackToYouTubesToday() throws Exception {
        LocalDate today = LocalDate.now(PT);
        org.junit.jupiter.api.Assumptions.assumeTrue(lastAsked().isAfter(today),
                "Between 00:00 and 02:00 in Los Angeles the newest date anywhere is YouTube's today.");
        java.util.concurrent.atomic.AtomicBoolean refused = (java.util.concurrent.atomic.AtomicBoolean)
                org.springframework.test.util.ReflectionTestUtils.getField(youTubeApiClient, "futureEndRefused");
        try {
            WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1)
                    .withQueryParam("endDate", equalTo(lastAsked().toString()))
                    .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                            .withBody("{\"error\":{\"code\":400,\"message\":\"Invalid value for endDate.\"}}")));
            Connected connected = connect();
            UUID accountId = addChannel(connected);
            syncWorker.runOnce();

            assertThat(lastAnalyticsJob(accountId)).containsEntry("status", "SUCCEEDED")
                    .containsEntry("range_end", java.sql.Date.valueOf(lastAsked()))
                    .containsEntry("reported_to", java.sql.Date.valueOf(yesterday));
            assertThat(storedViews(accountId, yesterday)).isNotNull();
            WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                    .withQueryParam("endDate", equalTo(today.toString())));
            assertThat(refused.get()).isTrue();

            // Later requests end on YouTube's today directly: no second refusal.
            WIREMOCK.resetRequests();
            mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId)
                            .header("Authorization", connected.session().bearer()))
                    .andExpect(status().isAccepted());
            syncWorker.runOnce();
            WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports"))
                    .withQueryParam("endDate", equalTo(lastAsked().toString())));
            WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                    .withQueryParam("endDate", equalTo(today.toString())));
            assertThat(lastAnalyticsJob(accountId)).containsEntry("status", "SUCCEEDED");
        } finally {
            refused.set(false);
        }
    }

    /**
     * The 18 November scenario, relative to today (T, Pacific Time): YouTube has released up to T-2. Every run asks
     * up to T; T-1 is stored by the first run after YouTube releases it, T by the first run after that; a revised
     * value replaces the stored one without a duplicate; an empty answer stores nothing and leaves the days pending.
     * Each job records the days YouTube actually returned beside the days it asked for.
     */
    @Test
    void todayIsAskedForAndEachDayIsStoredOnTheFirstRunAfterYouTubeReleasesIt() throws Exception {
        LocalDate today = LocalDate.now(PT);
        LocalDate t1 = today.minusDays(1);
        LocalDate t2 = today.minusDays(2);
        LocalDate t3 = today.minusDays(3);
        stubPublishedDays(Map.of(t3, 90, t2, 100));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        assertThat(lastAnalyticsJob(accountId))
                .containsEntry("range_end", java.sql.Date.valueOf(lastAsked()))
                .containsEntry("reported_from", java.sql.Date.valueOf(t3))
                .containsEntry("reported_to", java.sql.Date.valueOf(t2));
        // Date presets end on the newest released day (T-2, decision #68). A count card for such a period shows the
        // count retrieved today (1,230 subscribers), not one from the day after the period's end; a period ending
        // before the newest released day keeps the count at its end (none was recorded then).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", t2.minusDays(6).toString()).param("to", t2.toString())
                        .param("metrics", "youtube.channel.subscribers").param("compare", "NONE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].current.value").value(1230));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", t3.minusDays(6).toString()).param("to", t3.toString())
                        .param("metrics", "youtube.channel.subscribers").param("compare", "NONE"))
                .andExpect(jsonPath("$.items[0].current.value").value(nullValue()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(t1.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingTo").value(lastAsked().toString()))
                // Each pending day on YouTube's clock: T-1 is over and not released, T is still running there, and the
                // newest date anywhere (when it is after T) has not begun there yet.
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[0].date").value(t1.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[0].state").value("NOT_RELEASED"))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[1].date").value(today.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[1].state").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[1].endsAt")
                        .value(today.plusDays(1).atStartOfDay(PT).toInstant().toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingDays.length()")
                        .value(lastAsked().isAfter(today) ? 3 : 2))
                // A complete day (T-1) is missing while the delay is still being learned: waiting for YouTube.
                .andExpect(jsonPath("$.syncStatus.categories[0].state").value("WAITING"));
        if (lastAsked().isAfter(today)) {
            mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                    .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[2].date").value(lastAsked().toString()))
                    .andExpect(jsonPath("$.syncStatus.analytics.pendingDays[2].state").value("NOT_STARTED"));
        }

        // YouTube releases T-1: the next run (asking up to T again) stores it; only T stays pending.
        stubPublishedDays(Map.of(t3, 90, t2, 100, t1, 110));
        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(today.minusDays(6).toString()))
                .withQueryParam("endDate", equalTo(lastAsked().toString())));
        assertThat(storedViews(accountId, t1)).isEqualByComparingTo("110");
        assertThat(lastAnalyticsJob(accountId))
                .containsEntry("job_type", "ACCOUNT_METRICS")
                .containsEntry("range_start", java.sql.Date.valueOf(today.minusDays(6)))
                .containsEntry("range_end", java.sql.Date.valueOf(lastAsked()))
                .containsEntry("reported_to", java.sql.Date.valueOf(t1));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.account.dataAvailableThrough").value(t1.toString()))
                .andExpect(jsonPath("$.syncStatus.analytics.pendingFrom").value(today.toString()))
                .andExpect(jsonPath("$.syncStatus.categories[0].state").value("CURRENT"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/sync-jobs").header("Authorization", bearer)
                        .param("accountId", accountId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.jobType=='ACCOUNT_METRICS')].reportedTo", hasItem(t1.toString())))
                .andExpect(jsonPath("$.items[?(@.jobType=='ACCOUNT_METRICS')].rangeEnd", hasItem(lastAsked().toString())));

        // YouTube releases T and revises T-1: T is stored, T-1 replaced; one row per metric and day.
        stubPublishedDays(Map.of(t3, 90, t2, 100, t1, 115, today, 40));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        assertThat(storedViews(accountId, today)).isEqualByComparingTo("40");
        assertThat(storedViews(accountId, t1)).isEqualByComparingTo("115");
        for (LocalDate day : List.of(t3, t2, t1, today)) {
            assertThat(storedRows(accountId, "youtube.views", day)).as("views rows on %s", day).isEqualTo(1);
            assertThat(storedRows(accountId, "youtube.likes", day)).as("likes rows on %s", day).isEqualTo(1);
        }
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.account.dataAvailableThrough").value(today.toString()))
                // Only the newest date anywhere can still be pending: it has not begun in Los Angeles yet.
                .andExpect(lastAsked().isAfter(today)
                        ? jsonPath("$.syncStatus.analytics.pendingFrom").value(lastAsked().toString())
                        : jsonPath("$.syncStatus.analytics.pendingFrom").value(nullValue()));

        // An empty answer (YouTube returns no rows): nothing is stored, nothing becomes zero, no returned range.
        Integer before = jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ? "
                + "AND period_type = 'DAY'", Integer.class, accountId);
        stubPublishedDays(Map.of());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ? "
                + "AND period_type = 'DAY'", Integer.class, accountId)).isEqualTo(before);
        assertThat(storedViews(accountId, today)).isEqualByComparingTo("40");
        assertThat(lastAnalyticsJob(accountId))
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("reported_from", null)
                .containsEntry("reported_to", null);
    }

    /**
     * YouTube revises a day older than the 7-day revision window. Incremental runs do not read it again; the history
     * refresh (every 30 days, the last 400 days, channel daily analytics only) does and replaces the value. A full
     * history import counts as a refresh.
     */
    @Test
    void olderDaysYouTubeRevisesAreReadAgainByTheHistoryRefresh() throws Exception {
        LocalDate today = LocalDate.now(PT);
        LocalDate old = today.minusDays(100);
        stubPublishedDays(Map.of(old, 50, today.minusDays(2), 100, yesterday, 110));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();
        assertThat(storedViews(accountId, old)).isEqualByComparingTo("50");
        assertThat(syncState(accountId)).containsKey("sync.historyRefreshedAt");
        // Right after the import nothing is due in the analytics track (the refresh is 30 days away).
        syncPlanner.planAccountSyncs();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM sync_jobs WHERE platform_account_id = ? "
                + "AND job_type = 'HISTORY_REFRESH'", Integer.class, accountId)).isZero();
        syncWorker.runOnce();

        // 31 days later (the stored refresh time moved back) the planner queues a history refresh between full syncs.
        jdbcTemplate.update("UPDATE platform_account_sync_state SET state_value = ? WHERE platform_account_id = ? "
                + "AND state_key = 'sync.historyRefreshedAt'", Instant.now().minus(31, ChronoUnit.DAYS).toString(),
                accountId);
        syncPlanner.planAccountSyncs();
        Map<String, Object> job = jdbcTemplate.queryForMap("SELECT range_start, range_end, trigger FROM sync_jobs "
                + "WHERE platform_account_id = ? AND job_type = 'HISTORY_REFRESH' AND status = 'QUEUED'", accountId);
        LocalDate start = ((java.sql.Date) job.get("range_start")).toLocalDate();
        // From the account's first stored day (newer than today - 399) up to today.
        assertThat(start).isEqualTo(jdbcTemplate.queryForObject("SELECT history_available_from FROM platform_accounts "
                + "WHERE id = ?", LocalDate.class, accountId));
        assertThat(start).isAfterOrEqualTo(today.minusDays(399));
        assertThat(job).containsEntry("range_end", java.sql.Date.valueOf(lastAsked())).containsEntry("trigger", "SCHEDULED");

        // YouTube has revised the old day; only a request reaching back that far sees it.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .withQueryParam("startDate", equalTo(start.toString()))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"views"},{"name":"engagedViews"},{"name":"estimatedMinutesWatched"},
                          {"name":"averageViewDuration"},{"name":"averageViewPercentage"},{"name":"subscribersGained"},
                          {"name":"subscribersLost"},{"name":"likes"},{"name":"comments"},{"name":"shares"}],
                         "rows":[["%s",55,35,165,95,44.5,5,1,10,2,1],["%s",110,90,330,95,44.5,5,1,10,2,1]]}"""
                        .formatted(old, yesterday))));
        WIREMOCK.resetRequests();
        syncWorker.runOnce();
        assertThat(lastAnalyticsJob(accountId))
                .containsEntry("job_type", "HISTORY_REFRESH")
                .containsEntry("status", "SUCCEEDED")
                .containsEntry("reported_from", java.sql.Date.valueOf(old))
                .containsEntry("reported_to", java.sql.Date.valueOf(yesterday));
        assertThat(storedViews(accountId, old)).isEqualByComparingTo("55");
        assertThat(storedRows(accountId, "youtube.views", old)).isEqualTo(1);
        // Channel daily analytics only: no per-video analytics and no report files in this job.
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day,video")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")));
        assertThat(Instant.parse(syncState(accountId).get("sync.historyRefreshedAt")))
                .isAfter(Instant.now().minus(5, ChronoUnit.MINUTES));
        assertThat(jdbcTemplate.queryForObject("SELECT message FROM sync_logs l JOIN sync_jobs j ON j.id = l.sync_job_id "
                + "WHERE j.platform_account_id = ? AND j.job_type = 'HISTORY_REFRESH' AND l.event = 'ANALYTICS_SYNCED'",
                String.class, accountId)).contains("up to " + yesterday);

        // Done: not queued again until the next interval.
        syncPlanner.planAccountSyncs();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM sync_jobs WHERE platform_account_id = ? "
                + "AND job_type = 'HISTORY_REFRESH'", Integer.class, accountId)).isEqualTo(1);
    }

    @Test
    void currentStatisticsAndDailyAnalyticsAreRecordedSeparatelyWhenOneFails() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();

        // YouTube Analytics fails while the Data API works: the new counts are saved, the analytics failure is reported.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day"))
                .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":500,\"message\":\"An internal error has occurred.\"}}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).atPriority(1).withQueryParam("id", equalTo(CHANNEL_ID))
                .willReturn(okJson(channelJson(CHANNEL_ID, "Owner Channel", "@ownerchannel", "1240", "500100", "42"))));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        jdbcTemplate.update("UPDATE sync_jobs SET max_attempts = 1 WHERE platform_account_id = ? AND status = 'QUEUED'", accountId);
        syncWorker.runOnce();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.syncStatus.state").value("SYNC_FAILED"))
                .andExpect(jsonPath("$.syncStatus.statistics.error").value(nullValue()))
                .andExpect(jsonPath("$.syncStatus.analytics.error").exists());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.channel.subscribers' AND m.platform_account_id = ?
                ORDER BY m.period_start DESC LIMIT 1""", Integer.class, accountId)).isEqualTo(1240);

        // Analytics work again; then the Data API fails on a statistics refresh: only the statistics report an error,
        // and the account is not marked as failing for it.
        stubPublishedDays(Map.of(yesterday, 140));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).atPriority(1).withQueryParam("id", equalTo(CHANNEL_ID))
                .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":500,\"message\":\"Backend Error\"}}")));
        jdbcTemplate.update("UPDATE platform_accounts SET statistics_attempted_at = now() - interval '1 hour' WHERE id = ?", accountId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/statistics/refresh").header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(1));
        jdbcTemplate.update("UPDATE sync_jobs SET max_attempts = 1 WHERE platform_account_id = ? AND status = 'QUEUED'", accountId);
        syncWorker.runOnce();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.account.status").value("ACTIVE"))
                .andExpect(jsonPath("$.syncStatus.statistics.error").exists())
                .andExpect(jsonPath("$.syncStatus.analytics.error").value(nullValue()));
        // A failed refresh is listed in the activity feed; successful ones are not (they run every half hour).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/activity").header("Authorization", bearer))
                .andExpect(jsonPath("$.items[?(@.title =~ /Statistics refresh failed.*/)]").isNotEmpty());
    }

    @Test
    void openingTheDashboardRefreshesStaleStatisticsAndSyncNowRunsBesideAWaitingRefresh() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        var refresh = MockMvcRequestBuilders.post("/api/accounts/statistics/refresh").header("Authorization", bearer);

        // Just synced: nothing to refresh.
        mockMvc.perform(refresh).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(1))
                .andExpect(jsonPath("$.queued").value(0));
        // Older than the minimum age: one statistics job, and no second one while it waits.
        jdbcTemplate.update("UPDATE platform_accounts SET statistics_attempted_at = now() - interval '20 minutes' WHERE id = ?",
                accountId);
        mockMvc.perform(refresh).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(1))
                .andExpect(jsonPath("$.jobs[0].jobType").value("CHANNEL_STATISTICS"));
        mockMvc.perform(refresh).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(0))
                .andExpect(jsonPath("$.alreadyRunning").value(1));

        // Sync now while the refresh waits: the analytics run is queued beside it (statistics have their own track);
        // the refresh of the videos is not queued again because the statistics track already has a job.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobType").value("ACCOUNT_METRICS"))
                .andExpect(jsonPath("$.trigger").value("MANUAL"));
        assertThat(jdbcTemplate.queryForList("SELECT job_type FROM sync_jobs WHERE platform_account_id = ? "
                + "AND status IN ('QUEUED', 'RUNNING') ORDER BY job_type", String.class, accountId))
                .containsExactly("ACCOUNT_METRICS", "CHANNEL_STATISTICS");
        WIREMOCK.resetRequests();
        syncWorker.runOnce();
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("id", equalTo(CHANNEL_ID)));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day")));
        // The manual analytics run read analytics only; the statistics came from the refresh beside it.
        assertThat(jdbcTemplate.queryForList("SELECT l.event FROM sync_logs l JOIN sync_jobs j ON j.id = l.sync_job_id "
                + "WHERE j.platform_account_id = ? AND j.trigger = 'MANUAL' AND j.job_type = 'ACCOUNT_METRICS'", String.class,
                accountId)).contains("ANALYTICS_SYNCED", "COMPLETED").doesNotContain("STATISTICS_SYNCED");
        assertThat(jdbcTemplate.queryForList("SELECT l.event FROM sync_logs l JOIN sync_jobs j ON j.id = l.sync_job_id "
                + "WHERE j.platform_account_id = ? AND j.job_type = 'CHANNEL_STATISTICS'", String.class, accountId))
                .contains("STATISTICS_SYNCED");
        // While a statistics refresh runs, Sync now is accepted; while an analytics run waits, it is refused.
        jdbcTemplate.update("UPDATE platform_accounts SET statistics_attempted_at = now() - interval '20 minutes' WHERE id = ?",
                accountId);
        mockMvc.perform(refresh).andExpect(jsonPath("$.queued").value(1));
        jdbcTemplate.update("UPDATE sync_jobs SET status = 'RUNNING' WHERE platform_account_id = ? AND status = 'QUEUED'", accountId);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isAccepted());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("sync-already-running"));
        // Successful statistics refreshes stay out of the activity feed.
        jdbcTemplate.update("UPDATE sync_jobs SET status = 'SUCCEEDED', finished_at = now() WHERE platform_account_id = ? "
                + "AND status = 'RUNNING'", accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/activity").header("Authorization", bearer))
                .andExpect(jsonPath("$.items[?(@.title =~ /Statistics refresh.*/)]").isEmpty());
        // Another user's request refreshes nothing of this account.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/statistics/refresh")
                        .header("Authorization", registerAndLogin().bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(0));
    }

    @Test
    void concurrentRequestsRefreshAGoogleSignInOnlyOnce() throws Exception {
        Connected connected = connect();
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).atPriority(1).withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(okJson("""
                        {"access_token":"ya29.refreshed","expires_in":3599,"token_type":"Bearer",
                         "scope":"https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly"}""")
                        .withFixedDelay(500)));
        WIREMOCK.resetRequests();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<String> request = () -> {
            start.await();
            return tokenManagementService.connectionTokens(connected.connectionId(), PlatformCode.YOUTUBE).accessToken().reveal();
        };
        try {
            Future<String> first = pool.submit(request);
            Future<String> second = pool.submit(request);
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo("ya29.refreshed");
            assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo("ya29.refreshed");
        } finally {
            pool.shutdownNow();
        }
        // The second request waited for the first refresh and used its token instead of asking Google again.
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=refresh_token")));
    }

    @Test
    void readOnlyPageRequestsRenewAnExpiredGoogleSignIn() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        // The hourly sync has not run since the access token expired: the next page view has to renew it itself.
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).atPriority(1).withRequestBody(containing("grant_type=refresh_token"))
                .willReturn(okJson("""
                        {"access_token":"ya29.page-refresh","expires_in":3599,"token_type":"Bearer",
                         "scope":"https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly"}""")));
        WIREMOCK.resetRequests();
        String from = LocalDate.now().minusDays(7).toString();
        String to = LocalDate.now().minusDays(1).toString();

        // Audience and the overview run in read-only transactions; renewing the sign-in must still work there.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId).header("Authorization", bearer)
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("YOUTUBE"));

        // Renewed once, saved, and used for the YouTube requests that followed.
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=refresh_token")));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM oauth_credentials WHERE access_token_expires_at > now() + interval '30 minutes'", Integer.class))
                .isEqualTo(1);
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withHeader("Authorization", equalTo("Bearer ya29.page-refresh")));
    }

    @Test
    void lifetimeViewsAreStoredAsYouTubeAnalyticsReportsThem() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();
        // Lifetime views as YouTube Analytics reports them (all videos), beside the Data API's public-videos count.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.lifetime_views' AND m.platform_account_id = ?""", Integer.class, accountId)).isEqualTo(999);
    }

    @Test
    void aPassingReportingApiErrorIsRetriedOnceAndImpressionsAreStored() throws Exception {
        // YouTube's Reporting API answers HTTP 500 to the first listing, then the files as usual (real case, Nov 17).
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")).atPriority(1).inScenario("reach")
                .whenScenarioStateIs(com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED)
                .willReturn(aResponse().withStatus(500).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":500,\"message\":\"Internal error encountered.\"}}"))
                .willSetStateTo("recovered"));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcTemplate.queryForList("""
                SELECT m.value::int FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.impressions' AND m.platform_account_id = ? ORDER BY m.period_start""",
                Integer.class, accountId)).containsExactly(1500, 1600);
        WIREMOCK.verify(2, getRequestedFor(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")));
    }

    @Test
    void impressionReportProblemsDoNotFailTheSync() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs")).atPriority(1).willReturn(aResponse().withStatus(503)));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();

        Map<String, Object> job = jdbcTemplate.queryForMap(
                "SELECT status, error_message FROM sync_jobs WHERE platform_account_id = ?", accountId);
        assertThat(job.get("status")).isEqualTo("PARTIAL");
        assertThat(job.get("error_message").toString()).contains("Impressions could not be read");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("ACTIVE");
        // Everything else was stored.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM content_metrics cm JOIN metric_definitions d ON d.id = cm.metric_definition_id
                WHERE d.code = 'youtube.video.period_views'""", Integer.class)).isPositive();
        assertThat(syncState(accountId)).doesNotContainKey("youtube.reach.jobId");
    }

    /** Signs in with Google for the given session and returns the new connection id. */
    UUID connectWith(Session session) throws Exception {
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                .header("Authorization", session.bearer())).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback")
                        .param("state", state).param("code", "auth-code").cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound()).andReturn();
        String location = callback.getResponse().getHeader("Location");
        return UUID.fromString(location.replaceAll(".*/connections/([^/]+)/select.*", "$1"));
    }

    @Test
    void eachManagedChannelIsConnectedWithItsOwnSignInAndNamedAfterTheChannel() throws Exception {
        Session session = registerAndLogin();
        UUID first = connectWith(session);

        // Second sign-in: Google identity (and token) of another Brand Account channel managed by the same person.
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).atPriority(1).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"ya29.economy-access","expires_in":3599,"refresh_token":"1//economy-refresh",
                         "scope":"openid https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly",
                         "token_type":"Bearer"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/userinfo")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer ya29.economy-access")).willReturn(okJson("""
                {"sub":"google-sub-brand-economy","email":"ams-economy-1234@pages.plusgoogle.com"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("mine", equalTo("true")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer ya29.economy-access"))
                .willReturn(okJson(channelJson(PUBLIC_CHANNEL_ID, "AMS Economy", "@amseconomy", "5000", "90000", "12"))));
        UUID second = connectWith(session);
        assertThat(second).isNotEqualTo(first);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[*].externalUserName", hasItem("Owner Channel")))
                .andExpect(jsonPath("$.items[*].externalUserName", hasItem("AMS Economy")));
        for (UUID[] pair : new UUID[][] {{first}, {second}}) {
            String body = mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", pair[0])
                            .header("Authorization", session.bearer()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String channelId = JsonPath.read(body, "$.items[0].externalAccountId");
            mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", pair[0])
                            .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"externalAccountIds\":[\"" + channelId + "\"]}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.results[0].outcome").value("ADDED"));
        }
        assertThat(jdbcTemplate.queryForList("""
                SELECT display_name FROM platform_accounts WHERE owner_user_id = ? AND removed_at IS NULL ORDER BY 1""",
                String.class, session.userId())).containsExactly("AMS Economy", "Owner Channel");
    }

    @Test
    void overviewStillLoadsWhenAnAccountsAuthorizationIsGone() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();
        String bearer = connected.session().bearer();
        String from = yesterday.minusDays(6).toString();
        String to = yesterday.toString();

        // Stored authorization missing while the account still looks active: the live YouTube total fails, and that
        // failure must not roll back (and break) the whole overview.
        jdbcTemplate.update("DELETE FROM oauth_credentials");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].platform").value("YOUTUBE"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/comparisons").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("metrics", "youtube.views"))
                .andExpect(status().isOk());

        // An account that must be reconnected is shown without calling the platform.
        jdbcTemplate.update("UPDATE platform_accounts SET status = 'NEEDS_REAUTH' WHERE id = ?", accountId);
        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", bearer)
                        .param("from", from).param("to", to).param("compare", "PREVIOUS_PERIOD"))
                .andExpect(status().isOk());
        WIREMOCK.verify(0, com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlPathEqualTo("/v2/reports")));
    }

    @Test
    void disabledGoogleApiIsReportedAsConfigurationProblemAndRecoversWithSyncNow() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        // Google's answer when the YouTube Analytics API is not enabled in the OAuth client's Cloud project.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).willReturn(aResponse().withStatus(403)
                .withHeader("Content-Type", "application/json")
                .withBody("""
                        {"error":{"code":403,"message":"YouTube Analytics API has not been used in project 123456789012 before or it is disabled. Enable it by visiting https://console.developers.google.com/apis/api/youtubeanalytics.googleapis.com/overview?project=123456789012 then retry.",
                          "errors":[{"message":"disabled","domain":"usageLimits","reason":"accessNotConfigured"}],"status":"PERMISSION_DENIED"}}""")));
        syncWorker.runOnce();

        Map<String, Object> job = jdbcTemplate.queryForMap(
                "SELECT status, error_code, error_message FROM sync_jobs WHERE platform_account_id = ?", accountId);
        assertThat(job.get("status")).isEqualTo("FAILED");
        assertThat(job.get("error_code")).isEqualTo("PLATFORM_NOT_CONFIGURED");
        assertThat(job.get("error_message").toString()).contains("youtubeanalytics.googleapis.com").contains("not enabled");
        // Not a permission problem: the owner's authorization stays valid and no reconnect is required.
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("SYNC_FAILING");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connected.connectionId())).isEqualTo("ACTIVE");

        // The operator enables the API; "Sync now" then succeeds.
        WIREMOCK.resetMappings();
        stubPlatform();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isAccepted());
        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("ACTIVE");
    }

    @Test
    void channelWithoutPublicVideosSyncsSuccessfully() throws Exception {
        // YouTube answers 404 playlistNotFound for the uploads playlist of a channel that has no public videos.
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).atPriority(1)
                .willReturn(aResponse().withStatus(404).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":404,\"message\":\"The playlist identified with the request's "
                                + "playlistId parameter cannot be found.\",\"errors\":[{\"reason\":\"playlistNotFound\"}]}}")));
        Session session = registerAndLogin();
        MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID accountId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.id"));

        syncWorker.runOnce();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class,
                accountId)).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM content_items WHERE platform_account_id = ?",
                Integer.class, accountId)).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.channel.subscribers' AND m.platform_account_id = ?""", Integer.class, accountId))
                .isEqualTo(1);
        // Only Google OAuth client credentials make "Connect" available; the API key alone enables public tracking.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations").header("Authorization", session.bearer()))
                .andExpect(jsonPath("$.items[?(@.platform=='YOUTUBE')].configured", hasItem(true)))
                .andExpect(jsonPath("$.items[?(@.platform=='YOUTUBE')].publicAccessConfigured", hasItem(true)))
                .andExpect(jsonPath("$.items[?(@.platform=='FACEBOOK')].publicAccessConfigured", hasItem(false)));
    }

    @Test
    void administratorsSeeEveryUsersAccountsWithTheirOwner() throws Exception {
        Session owner = registerAndLogin();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", owner.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isCreated());

        // A normal user only ever sees their own accounts, without owner details.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", owner.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].owner").value(nullValue()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").param("scope", "ALL")
                        .header("Authorization", owner.bearer()))
                .andExpect(status().isForbidden());

        Session admin = registerAndLoginAdmin();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").param("scope", "ALL")
                        .header("Authorization", admin.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].displayName").value("Public Channel"))
                .andExpect(jsonPath("$.items[0].owner.email").value(owner.email()))
                .andExpect(jsonPath("$.items[0].owner.id").value(owner.userId().toString()));
        // Administrators see metadata only: other users' analytics stay private.
        String accountId = jdbcTemplate.queryForObject("SELECT id::text FROM platform_accounts WHERE owner_user_id = ?",
                String.class, owner.userId());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/metrics", accountId)
                        .header("Authorization", admin.bearer())
                        .param("from", LocalDate.now(PT).minusDays(7).toString())
                        .param("to", LocalDate.now(PT).minusDays(1).toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void publicChannelIsTrackedWithTheApiKeyAndPurgedAfterThirtyDays() throws Exception {
        Session session = registerAndLogin();
        MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessMode").value("PUBLIC"))
                .andExpect(jsonPath("$.externalAccountId").value(PUBLIC_CHANNEL_ID))
                .andReturn();
        UUID accountId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.id"));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("account-already-added"));

        syncWorker.runOnce();
        // Public channels show subscribers, lifetime views and public videos as headline numbers.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/analytics/overview").header("Authorization", session.bearer())
                        .param("from", yesterday.minusDays(6).toString()).param("to", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.platforms[0].kpis[*].metricCode", hasItem("youtube.channel.subscribers")))
                .andExpect(jsonPath("$.platforms[0].kpis[*].metricCode", hasItem("youtube.channel.total_views")))
                .andExpect(jsonPath("$.platforms[0].kpis[*].metricCode", hasItem("youtube.channel.video_count")))
                .andExpect(jsonPath("$.platforms[0].kpis[?(@.metricCode=='youtube.channel.video_count')].current.value",
                        hasItem(310.0)));
        Map<String, Object> subscribers = jdbcTemplate.queryForMap("""
                SELECT m.value, m.access_basis, array_to_string(m.quality_flags, ',') AS flags
                FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.channel.subscribers' AND m.platform_account_id = ?""", accountId);
        assertThat(subscribers.get("access_basis")).isEqualTo("PUBLIC");
        assertThat(subscribers.get("flags").toString()).contains("ROUNDED");
        assertThat(((java.math.BigDecimal) subscribers.get("value")).intValue()).isEqualTo(98700);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/audience", accountId)
                        .header("Authorization", session.bearer())
                        .param("from", yesterday.minusDays(6).toString()).param("to", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.unavailableReason", containsString("owner's sign-in")))
                .andExpect(jsonPath("$.breakdowns").isEmpty());

        jdbcTemplate.update("UPDATE account_metrics SET collected_at = now() - interval '31 days' WHERE platform_account_id = ?",
                accountId);
        jdbcTemplate.update("UPDATE content_items SET metadata_refreshed_at = now() - interval '31 days' WHERE platform_account_id = ?",
                accountId);
        assertThat(dataRetentionService.purgeExpiredPublicData()).isPositive();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM account_metrics WHERE platform_account_id = ?",
                Integer.class, accountId)).isZero();
    }

    @Test
    void callbackRejectsMissingBindingReusedStateAndDeniedConsent() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                .header("Authorization", session.bearer())).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");

        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", state).param("code", "x"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("oauthError=oauth-state-mismatch")));
        // The state was consumed by the first (rejected) attempt and cannot be replayed.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", state)
                        .param("code", "x").cookie(binding))
                .andExpect(header().string("Location", containsString("oauthError=oauth-state-invalid")));

        MvcResult second = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                .header("Authorization", session.bearer())).andReturn();
        String secondState = UriComponentsBuilder.fromUriString(
                JsonPath.<String>read(second.getResponse().getContentAsString(), "$.authorizationUrl"))
                .build().getQueryParams().getFirst("state");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", secondState)
                        .param("error", "access_denied").cookie(second.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(header().string("Location", containsString("oauthError=oauth-consent-denied")))
                .andExpect(header().string("Location", containsString("platformError=access_denied")));
        // Other platform errors keep their code (shown to the user); unexpected values are not echoed.
        for (String[] c : new String[][] {{"admin_policy_enforced", "admin_policy_enforced"}, {"<script>", "unrecognized"}}) {
            MvcResult next = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                    .header("Authorization", session.bearer())).andReturn();
            String nextState = UriComponentsBuilder.fromUriString(
                    JsonPath.<String>read(next.getResponse().getContentAsString(), "$.authorizationUrl"))
                    .build().getQueryParams().getFirst("state");
            mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", nextState)
                            .param("error", c[0]).param("error_description", "Line one\nline two")
                            .cookie(next.getResponse().getCookie("pdd_oauth_binding")))
                    .andExpect(header().string("Location", containsString("oauthError=oauth-platform-error")))
                    .andExpect(header().string("Location", containsString("platformError=" + c[1])));
        }
        assertThat(jdbcTemplate.queryForList(
                "SELECT details FROM audit_logs WHERE action = 'OAUTH_CALLBACK_REJECTED' AND details LIKE '%platformError%'",
                String.class))
                .hasSize(3)
                .anySatisfy(d -> assertThat(d).contains("\"platformError\":\"admin_policy_enforced\"")
                        .contains("\"platformErrorDescription\":\"Line one line two\""));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", "forged").param("code", "x"))
                .andExpect(header().string("Location", containsString("oauthError=oauth-state-invalid")));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isZero();
    }

    @Test
    void failedTokenSaveRollsBackTheConnectionAndReportsIt() throws Exception {
        Session session = registerAndLogin();
        // The connection row is written first; failing afterwards must not leave a connection without credentials.
        doThrow(new IllegalStateException("simulated failure")).when(tokenManagementService)
                .storeConnectionTokens(any(), any());
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/connect")
                .header("Authorization", session.bearer())).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");

        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", state)
                        .param("code", "auth-code").cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("/platforms?oauthError=connection-save-failed")));

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_logs WHERE action = 'CONNECTION_FAILED' AND details LIKE '%connection-save-failed%'",
                Integer.class)).isEqualTo(1);
    }

    @Test
    void quotaExhaustionRequeuesTheJobAndExpiredTokensAreRefreshed() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();

        // Expired access token: the next sync must refresh it with the stored refresh token. The project's Data API
        // quota is used up, so the statistics refresh waits for the quota reset instead of failing.
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        for (String path : List.of("/youtube/v3/channels", "/youtube/v3/playlistItems", "/youtube/v3/videos")) {
            WIREMOCK.stubFor(get(urlPathEqualTo(path)).atPriority(1).willReturn(aResponse().withStatus(403)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"error\":{\"code\":403,\"message\":\"quota\",\"errors\":[{\"reason\":\"quotaExceeded\"}]}}")));
        }
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/statistics/sync", accountId)
                        .header("Authorization", connected.session().bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.trigger").value("MANUAL"));
        syncWorker.runOnce();

        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=refresh_token")));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/activity").header("Authorization", connected.session().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.type=='TOKEN_REFRESHED')].connectionId",
                        hasItem(connected.connectionId().toString())));
        Map<String, Object> job = jdbcTemplate.queryForMap("""
                SELECT status, next_attempt_at > now() AS deferred FROM sync_jobs
                WHERE platform_account_id = ? AND trigger = 'MANUAL'""", accountId);
        assertThat(job.get("status")).isEqualTo("QUEUED");
        assertThat(job.get("deferred")).isEqualTo(true);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM sync_logs WHERE event = 'QUOTA_EXHAUSTED'", Integer.class))
                .isEqualTo(1);
    }

    // ---- Several Google accounts per dashboard user ------------------------------------------------------------

    static final String SECOND_ACCESS = "ya29.second-access";

    /** Next Google sign-ins return a different Google account whose channel hides its subscriber count. */
    void stubSecondGoogleAccount() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).atPriority(1).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"%s","expires_in":3599,"refresh_token":"1//second-refresh",
                         "refresh_token_expires_in":604799,
                         "scope":"openid https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly",
                         "token_type":"Bearer"}""".formatted(SECOND_ACCESS))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/userinfo")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer " + SECOND_ACCESS)).willReturn(okJson("""
                {"sub":"google-sub-second","email":"second@example.com"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("mine", equalTo("true")).atPriority(1)
                .withHeader("Authorization", equalTo("Bearer " + SECOND_ACCESS)).willReturn(okJson("""
                        {"items":[{"id":"%s","snippet":{"title":"Second Channel","customUrl":"@secondchannel"},
                          "statistics":{"viewCount":"7700","hiddenSubscriberCount":true,"videoCount":"9"},
                          "contentDetails":{"relatedPlaylists":{"uploads":"UUbbbbbbbbbbbbbbbbbbbbbb"}}}]}"""
                        .formatted(PUBLIC_CHANNEL_ID))));
    }

    /** Adds the given channel through the connection and returns the new account id. */
    UUID select(Session session, UUID connectionId, String channelId) throws Exception {
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select",
                                connectionId)
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + channelId + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[0].outcome").value("ADDED"))
                .andReturn();
        return UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId"));
    }

    void runAllSyncJobs() {
        for (int i = 0; i < 10 && syncWorker.runOnce() > 0; i++) {
            // drain the queue
        }
    }

    @Test
    void secondGoogleAccountIsAddedBesideTheFirstAndDisconnectingOneLeavesTheOther() throws Exception {
        Session session = registerAndLogin();
        UUID first = connectWith(session);
        UUID firstAccount = select(session, first, CHANNEL_ID);

        stubSecondGoogleAccount();
        UUID second = connectWith(session);
        assertThat(second).isNotEqualTo(first);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", second)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].externalAccountId").value(PUBLIC_CHANNEL_ID))
                // A hidden subscriber count is not shown.
                .andExpect(jsonPath("$.items[0].statistics[*].code").value(org.hamcrest.Matchers.contains("views", "videos")));
        UUID secondAccount = select(session, second, PUBLIC_CHANNEL_ID);

        // Each Google account keeps its own encrypted credentials and its own channels.
        assertThat(jdbcTemplate.queryForList("SELECT connection_id FROM oauth_credentials", UUID.class))
                .containsExactlyInAnyOrder(first, second);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[*].accountCount").value(org.hamcrest.Matchers.contains(1, 1)))
                // Google reported a 7-day refresh-token lifetime (Testing mode) for the second sign-in only.
                .andExpect(jsonPath("$.items[?(@.id=='" + second + "')].authorizationExpiresAt",
                        hasItem(org.hamcrest.Matchers.notNullValue())))
                .andExpect(jsonPath("$.items[?(@.id=='" + first + "')].authorizationExpiresAt",
                        org.hamcrest.Matchers.contains(nullValue())));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                        .param("connectionId", first.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(firstAccount.toString()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                        .param("connectionId", second.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(secondAccount.toString()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                        .param("connectionId", first.toString(), second.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(delete("/api/platform-connections/{id}", second).header("Authorization", session.bearer()))
                .andExpect(status().isNoContent());

        // Only the second Google account's token is revoked and deleted; the first keeps working.
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/revoke")).withRequestBody(containing("second-refresh")));
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/revoke")).withRequestBody(containing("test-refresh")));
        assertThat(jdbcTemplate.queryForList("SELECT connection_id FROM oauth_credentials", UUID.class))
                .containsExactly(first);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class, first))
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, firstAccount))
                .isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, secondAccount))
                .isEqualTo("NEEDS_REAUTH");
    }

    @Test
    void oneSignInWithSeveralChannelsAddsEachSelectedChannel() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("mine", equalTo("true")).atPriority(1)
                .willReturn(okJson("""
                        {"items":[
                          {"id":"%s","snippet":{"title":"Owner Channel"},"statistics":{"viewCount":"500000","subscriberCount":"1230","videoCount":"42"}},
                          {"id":"%s","snippet":{"title":"Second Channel"},"statistics":{"viewCount":"7700","subscriberCount":"55","videoCount":"9"}}]}"""
                        .formatted(CHANNEL_ID, PUBLIC_CHANNEL_ID))));
        Session session = registerAndLogin();
        UUID connection = connectWith(session);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connection)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connection)
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + CHANNEL_ID + "\",\"" + PUBLIC_CHANNEL_ID + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.results[*].outcome").value(org.hamcrest.Matchers.contains("ADDED", "ADDED")));

        // Selecting again does not create duplicates.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connection)
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + CHANNEL_ID + "\"]}"))
                .andExpect(jsonPath("$.results[0].outcome").value("ALREADY_ADDED"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                        .param("connectionId", connection.toString()))
                .andExpect(jsonPath("$.items.length()").value(2));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}", connection)
                        .header("Authorization", session.bearer()))
                .andExpect(jsonPath("$.accountCount").value(2));
    }

    @Test
    void reconnectWithoutANewRefreshTokenKeepsTheStoredOneAndSigningInAgainDoesNotDuplicate() throws Exception {
        Connected connected = connect();
        Session session = connected.session();
        UUID accountId = addChannel(connected);
        runAllSyncJobs();

        // Google may leave out the refresh token when the same account authorizes again.
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).atPriority(1).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"ya29.reconnected","expires_in":3599,
                         "scope":"openid https://www.googleapis.com/auth/youtube.readonly https://www.googleapis.com/auth/yt-analytics.readonly",
                         "token_type":"Bearer"}""")));
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect",
                        connected.connectionId()).header("Authorization", session.bearer()))
                .andExpect(status().isOk()).andReturn();
        String state = UriComponentsBuilder.fromUriString(
                JsonPath.<String>read(start.getResponse().getContentAsString(), "$.authorizationUrl"))
                .build().getQueryParams().getFirst("state");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/youtube/callback").param("state", state)
                        .param("code", "auth-code-again").cookie(start.getResponse().getCookie("pdd_oauth_binding")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("/connections/" + connected.connectionId())));

        // "Add account" with the same Google account updates the existing connection instead of adding a second one.
        assertThat(connectWith(session)).isEqualTo(connected.connectionId());
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM platform_connections", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM oauth_credentials WHERE refresh_token_enc IS NOT NULL",
                Integer.class)).isEqualTo(1);

        // The kept refresh token still renews the access token.
        jdbcTemplate.update("UPDATE oauth_credentials SET access_token_expires_at = now() - interval '1 minute'");
        WIREMOCK.resetRequests();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", session.bearer()))
                .andExpect(status().isAccepted());
        runAllSyncJobs();
        WIREMOCK.verify(postRequestedFor(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=refresh_token"))
                .withRequestBody(containing("test-refresh")));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_accounts WHERE id = ?", String.class, accountId))
                .isEqualTo("ACTIVE");
    }

    @Test
    void syncOneGoogleAccountOrAllAccountsAtOnce() throws Exception {
        Session session = registerAndLogin();
        UUID first = connectWith(session);
        UUID firstAccount = select(session, first, CHANNEL_ID);
        stubSecondGoogleAccount();
        UUID second = connectWith(session);
        UUID secondAccount = select(session, second, PUBLIC_CHANNEL_ID);
        runAllSyncJobs();

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", session.bearer()))
                .andExpect(jsonPath("$.items[0].lastSuccessfulSyncAt").exists())
                .andExpect(jsonPath("$.items[1].lastSuccessfulSyncAt").exists());

        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/sync", first)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(1))
                .andExpect(jsonPath("$.queued").value(1))
                .andExpect(jsonPath("$.jobs[0].accountId").value(firstAccount.toString()))
                .andExpect(jsonPath("$.jobs[0].trigger").value("MANUAL"));
        // Already queued: counted, not failed.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/sync", first)
                        .header("Authorization", session.bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.queued").value(0))
                .andExpect(jsonPath("$.alreadyRunning").value(1));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").param("platform", "YOUTUBE")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(2))
                .andExpect(jsonPath("$.queued").value(1))
                .andExpect(jsonPath("$.alreadyRunning").value(1))
                .andExpect(jsonPath("$.jobs[0].accountId").value(secondAccount.toString()));
        runAllSyncJobs();

        jdbcTemplate.update("UPDATE platform_accounts SET status = 'NEEDS_REAUTH' WHERE id = ?", secondAccount);
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", session.bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(2))
                .andExpect(jsonPath("$.queued").value(1))
                .andExpect(jsonPath("$.needsReauthorization").value(1));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").param("platform", "FACEBOOK")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(0));

        // Selected accounts only (Accounts page bulk action): the first is still queued from the sync above.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", session.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountIds\":[\"" + firstAccount + "\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(1))
                .andExpect(jsonPath("$.queued").value(0))
                .andExpect(jsonPath("$.alreadyRunning").value(1));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", session.bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountIds\":[\"" + secondAccount + "\",\"" + UUID.randomUUID() + "\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(1))
                .andExpect(jsonPath("$.needsReauthorization").value(1));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").param("platform", "FACEBOOK")
                        .header("Authorization", session.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountIds\":[\"" + firstAccount + "\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(0));
        String tooMany = java.util.stream.Stream.generate(() -> "\"" + UUID.randomUUID() + "\"").limit(501)
                .collect(java.util.stream.Collectors.joining(",", "{\"accountIds\":[", "]}"));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", session.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(tooMany))
                .andExpect(status().isBadRequest());

        // Overview counts: every platform and status listed, zero included.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/summary").header("Authorization", session.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.byStatus.ACTIVE").value(1))
                .andExpect(jsonPath("$.byStatus.NEEDS_REAUTH").value(1))
                .andExpect(jsonPath("$.byStatus.SYNC_FAILING").value(0))
                .andExpect(jsonPath("$.byStatus.REMOVED").doesNotExist())
                .andExpect(jsonPath("$.platforms.length()").value(4))
                .andExpect(jsonPath("$.platforms[?(@.platform=='YOUTUBE')].total", hasItem(2)))
                .andExpect(jsonPath("$.platforms[?(@.platform=='YOUTUBE')].byStatus.NEEDS_REAUTH", hasItem(1)))
                .andExpect(jsonPath("$.platforms[?(@.platform=='FACEBOOK')].total", hasItem(0)));

        // Only the listed accounts (the Accounts page's "just added" list).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                        .param("id", secondAccount.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(secondAccount.toString()));

        // Sorting by last successful sync: an account never synced comes last in either direction.
        jdbcTemplate.update("UPDATE platform_accounts SET last_successful_sync_at = NULL WHERE id = ?", secondAccount);
        for (String direction : List.of("desc", "asc")) {
            mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", session.bearer())
                            .param("sort", "lastSuccessfulSyncAt," + direction))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].id").value(firstAccount.toString()))
                    .andExpect(jsonPath("$.items[1].id").value(secondAccount.toString()));
        }
    }

    @Test
    void usersCannotSeeOrUseAnotherUsersGoogleAccounts() throws Exception {
        Connected owner = connect();
        UUID accountId = addChannel(owner);
        UUID connectionId = owner.connectionId();
        Session other = registerAndLogin();
        String bearer = other.bearer();

        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}", connectionId).header("Authorization", bearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/platform-connections/{id}/accounts", connectionId)
                        .header("Authorization", bearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connectionId)
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + CHANNEL_ID + "\"]}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/reconnect", connectionId)
                        .header("Authorization", bearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/sync", connectionId)
                        .header("Authorization", bearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/sync", accountId).header("Authorization", bearer))
                .andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", bearer)
                        .param("connectionId", connectionId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(0));
        // Naming another user's account in a bulk sync does nothing and reveals nothing.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/sync").header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountIds\":[\"" + accountId + "\"]}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.requested").value(0));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/summary").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts").header("Authorization", bearer)
                        .param("id", accountId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(delete("/api/platform-connections/{id}", connectionId).header("Authorization", bearer))
                .andExpect(status().isNotFound());

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM platform_connections WHERE id = ?", String.class,
                connectionId)).isEqualTo("ACTIVE");
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/revoke")));
    }

    static String playlistPage(String nextPageToken, String... videoIds) {
        String items = java.util.Arrays.stream(videoIds)
                .map(id -> "{\"contentDetails\":{\"videoId\":\"" + id + "\"}}")
                .collect(java.util.stream.Collectors.joining(","));
        return "{\"items\":[" + items + "]" + (nextPageToken == null ? "" : ",\"nextPageToken\":\"" + nextPageToken + "\"") + "}";
    }

    static String videoJson(String id, String title) {
        return """
                {"items":[{"id":"%s","snippet":{"title":"%s","publishedAt":"2026-10-01T10:00:00Z"},
                  "statistics":{"viewCount":"10","likeCount":"1","commentCount":"0"}}]}""".formatted(id, title);
    }

    @Test
    void everyVideoListIsReadAndAVideoListedSeveralTimesIsReadOnce() throws Exception {
        String suffix = UPLOADS.substring(2);
        // Long videos: ten pages (a whole collector call) that keep repeating one video, as YouTube's lists can.
        for (int page = 0; page < 10; page++) {
            var request = get(urlPathEqualTo("/youtube/v3/playlistItems")).atPriority(1)
                    .withQueryParam("playlistId", equalTo("UULF" + suffix));
            request = page == 0 ? request.withQueryParam("pageToken", absent())
                    : request.withQueryParam("pageToken", equalTo("p" + page));
            WIREMOCK.stubFor(request.willReturn(okJson(playlistPage(page < 9 ? "p" + (page + 1) : null, "vid00000001"))));
        }
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).atPriority(1)
                .withQueryParam("playlistId", equalTo("UUSH" + suffix)).willReturn(okJson(playlistPage(null, "vid00000002"))));
        // No live streams: YouTube answers 404 for that list, which is an empty list, not a failure.
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).atPriority(1)
                .withQueryParam("playlistId", equalTo("UULV" + suffix))
                .willReturn(aResponse().withStatus(404).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":404,\"message\":\"Not found.\",\"errors\":[{\"reason\":\"playlistNotFound\"}]}}")));
        // The uploads playlist repeats both videos and also lists one the other lists do not have.
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/playlistItems")).atPriority(1)
                .withQueryParam("playlistId", equalTo(UPLOADS))
                .willReturn(okJson(playlistPage(null, "vid00000001", "vid00000002", "vid00000004", "vid00000002"))));
        for (String id : List.of("vid00000001", "vid00000002", "vid00000004")) {
            WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/videos")).atPriority(1).withQueryParam("id", equalTo(id))
                    .willReturn(okJson(videoJson(id, "Video " + id))));
        }
        Session session = registerAndLogin();
        MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID accountId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.id"));

        syncWorker.runOnce();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        assertThat(jdbcTemplate.queryForList("SELECT external_content_id FROM content_items WHERE platform_account_id = ? "
                + "ORDER BY external_content_id", String.class, accountId))
                .containsExactly("vid00000001", "vid00000002", "vid00000004");
        // Each video was looked up once, although it was listed up to eleven times across two collector calls.
        WIREMOCK.verify(3, getRequestedFor(urlPathEqualTo("/youtube/v3/videos")));
        for (String id : List.of("vid00000001", "vid00000002", "vid00000004")) {
            WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/youtube/v3/videos")).withQueryParam("id", equalTo(id)));
        }
        for (String list : List.of("UULF" + suffix, "UUSH" + suffix, "UULV" + suffix, UPLOADS)) {
            WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/youtube/v3/playlistItems")).withQueryParam("playlistId", equalTo(list)));
        }
    }

    @Test
    void eachMetricTellsWhetherItIsStoredPendingWithoutDataFailedOrNeedsPermission() throws Exception {
        // YouTube has not produced an impressions file yet.
        WIREMOCK.stubFor(get(urlPathEqualTo(REPORTING + "/jobs/job-reach-1/reports")).atPriority(1).willReturn(okJson("{}")));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        LocalDate today = LocalDate.now(PT);

        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                // Daily values: stored, with the first and the newest day YouTube published.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].state", hasItem("AVAILABLE")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].firstDate",
                        hasItem(yesterday.minusDays(2).toString())))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].latestDate", hasItem(yesterday.toString())))
                // A current count: recorded today.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].state", hasItem("AVAILABLE")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].latestDate",
                        hasItem(today.toString())))
                // Impressions: waiting for YouTube's first report file, expected two days after the job was created.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].state", hasItem("PENDING")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].available", hasItem(true)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].expectedBy",
                        hasItem(today.plusDays(2).toString())))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].reason",
                        hasItem(containsString("within 48 hours"))))
                // The exact moment Google documents: 48 hours after the report job was created.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].expectedAt",
                        hasItem(Instant.parse(syncState(accountId).get("youtube.reach.jobCreatedAt"))
                                .plus(java.time.Duration.ofHours(48)).toString())))
                // Synced, but YouTube returned no dislikes at all: no data, never zero.
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.dislikes')].state", hasItem("NO_DATA")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.dislikes')].latestDate", hasItem(nullValue())));
        assertThat(syncState(accountId)).containsKey("youtube.reach.jobCreatedAt");

        // A daily metric whose values have all been zero for 90 days is inactive (left out of the dashboard's lists);
        // one with activity is not.
        jdbcTemplate.update("""
                UPDATE account_metrics m SET value = 0 FROM metric_definitions d
                WHERE d.id = m.metric_definition_id AND d.code = 'youtube.shares' AND m.platform_account_id = ?""", accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.shares')].inactive", hasItem(true)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].inactive", hasItem(false)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].inactive", hasItem(false)));

        // A failed analytics read marks the daily metrics failed; the current counts keep their own outcome.
        jdbcTemplate.update("UPDATE platform_accounts SET analytics_error = ? WHERE id = ?",
                "YouTube Analytics answered HTTP 500.", accountId);
        // A sign-in that manages but does not own the channel gets no impressions from the Reporting API.
        jdbcTemplate.update("INSERT INTO platform_account_sync_state (platform_account_id, state_key, state_value, updated_at) "
                + "VALUES (?, 'youtube.reach.notOwner', 'true', now())", accountId);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].state", hasItem("FAILED")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].reason",
                        hasItem("YouTube Analytics answered HTTP 500.")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].latestDate", hasItem(yesterday.toString())))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].state", hasItem("AVAILABLE")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].state", hasItem("PERMISSION_REQUIRED")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.impressions')].reason",
                        hasItem(containsString("owns it"))));

        // A publicly tracked channel: analytics need the owner's authorization; its counts wait for the first sync.
        MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/public")
                        .header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"platform\":\"YOUTUBE\",\"handleOrId\":\"@publicchannel\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID publicId = UUID.fromString(JsonPath.read(created.getResponse().getContentAsString(), "$.id"));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", publicId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].state", hasItem("PERMISSION_REQUIRED")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.views')].available", hasItem(false)))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].state", hasItem("PENDING")))
                .andExpect(jsonPath("$.capabilities[?(@.metricCode=='youtube.channel.subscribers')].reason",
                        hasItem(org.hamcrest.Matchers.notNullValue())));
    }

    Map<String, Object> video(String id) {
        return jdbcTemplate.queryForMap("""
                SELECT content_type, content_type_confirmed, duration_seconds, privacy_status, description, removed_at
                FROM content_items WHERE external_content_id = ?""", id);
    }

    BigDecimal currentVideoViews(String id) {
        return jdbcTemplate.queryForObject("""
                SELECT cm.value FROM content_metrics cm JOIN content_items ci ON ci.id = cm.content_item_id
                JOIN metric_definitions d ON d.id = cm.metric_definition_id
                WHERE ci.external_content_id = ? AND d.code = 'youtube.video.views' AND cm.period_type = 'INSTANT'
                ORDER BY cm.period_start DESC LIMIT 1""", BigDecimal.class, id);
    }

    @Test
    void videoStatisticsHaveTheirOwnTrackAndKeepRunningWhenYouTubeAnalyticsFails() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();

        // The history import read the lists: details from videos.list, each type from the list the video is on.
        assertThat(video("vid00000001")).containsEntry("content_type", "VIDEO").containsEntry("content_type_confirmed", true)
                .containsEntry("duration_seconds", 3723).containsEntry("privacy_status", "public")
                .containsEntry("description", "All about the first video.");
        assertThat(video("vid00000002")).containsEntry("content_type", "SHORT").containsEntry("content_type_confirmed", true)
                .containsEntry("duration_seconds", 45).containsEntry("privacy_status", "unlisted")
                .containsEntry("description", "");
        assertThat(jdbcTemplate.queryForObject("SELECT platform_created_on FROM platform_accounts WHERE id = ?",
                LocalDate.class, accountId)).isEqualTo(LocalDate.now(PT).minusYears(2));
        assertThat(currentVideoViews("vid00000001")).isEqualByComparingTo("1500");

        // From now on YouTube Analytics fails; YouTube counts more views, and the second video was deleted.
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"code\":500,\"message\":\"An internal error has occurred.\"}}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/youtube/v3/videos")).atPriority(1).willReturn(okJson("""
                {"items":[{"id":"vid00000001","snippet":{"title":"First video","publishedAt":"2026-10-01T10:00:00Z"},
                  "statistics":{"viewCount":"1750","likeCount":"130","commentCount":"15"},
                  "contentDetails":{"duration":"PT1H2M3S"},"status":{"privacyStatus":"public"}}]}""")));
        jdbcTemplate.update("UPDATE platform_accounts SET content_statistics_attempted_at = now() - interval '3 hours' "
                + "WHERE id = ?", accountId);
        WIREMOCK.resetRequests();
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(1);
        syncWorker.runOnce();

        assertThat(jdbcTemplate.queryForObject("SELECT job_type || ' ' || trigger || ' ' || status FROM sync_jobs "
                + "WHERE platform_account_id = ? ORDER BY created_at DESC LIMIT 1", String.class, accountId))
                .isEqualTo("CONTENT_METRICS SCHEDULED SUCCEEDED");
        // Only the Data API: the channel, then the stored videos (the lists were read less than six hours ago).
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/youtube/v3/playlistItems")));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/youtube/v3/videos"))
                .withQueryParam("id", equalTo("vid00000001,vid00000002")));
        assertThat(currentVideoViews("vid00000001")).isEqualByComparingTo("1750");
        // The deleted video leaves the lists (its history is deleted 30 days later); the details are kept.
        assertThat(video("vid00000002").get("removed_at")).isNotNull();
        assertThat(video("vid00000001")).containsEntry("description", "All about the first video.");
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/content", accountId).header("Authorization", bearer)
                        .param("from", yesterday.minusDays(6).toString()).param("to", yesterday.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1));
        // Each track reports its own time; the daily analytics are untouched by the statistics refresh.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.contentStatistics.lastRetrievedAt").exists())
                .andExpect(jsonPath("$.syncStatus.contentStatistics.error").value(nullValue()))
                .andExpect(jsonPath("$.syncStatus.analytics.error").value(nullValue()))
                .andExpect(jsonPath("$.account.platformCreatedOn").value(LocalDate.now(PT).minusYears(2).toString()));
        assertThat(jdbcTemplate.queryForObject("SELECT data_available_through FROM platform_accounts WHERE id = ?",
                LocalDate.class, accountId)).isEqualTo(yesterday);
    }

    @Test
    void statisticsAndAnalyticsAreQueuedAndRunSideBySideForOneAccount() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();

        // Both tracks are due at once: each gets its own job, and both run.
        jdbcTemplate.update("UPDATE platform_accounts SET last_sync_at = now() - interval '7 hours', "
                + "content_statistics_attempted_at = now() - interval '3 hours' WHERE id = ?", accountId);
        assertThat(syncPlanner.planAccountSyncs()).isEqualTo(2);
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}", accountId).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus.state").value("SYNCING"))
                .andExpect(jsonPath("$.syncStatus.activeJob.jobType").value("ACCOUNT_METRICS"))
                .andExpect(jsonPath("$.syncStatus.reason", containsString("while the current statistics are refreshed")));
        // A second plan queues nothing more: one active job per account and track.
        assertThat(syncPlanner.planAccountSyncs()).isZero();
        assertThat(syncWorker.runOnce()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForList("SELECT job_type || ' ' || status FROM sync_jobs WHERE platform_account_id = ? "
                + "AND trigger = 'SCHEDULED' ORDER BY job_type", String.class, accountId))
                .containsExactly("ACCOUNT_METRICS SUCCEEDED", "CONTENT_METRICS SUCCEEDED");
        // The scheduled analytics run did not read the channel statistics: that is the statistics track's work.
        assertThat(jdbcTemplate.queryForList("SELECT l.event FROM sync_logs l JOIN sync_jobs j ON j.id = l.sync_job_id "
                + "WHERE j.platform_account_id = ? AND j.job_type = 'ACCOUNT_METRICS'", String.class, accountId))
                .doesNotContain("STATISTICS_SYNCED");
    }

    @Test
    void perVideoEngagementFallsBackToTheEarlierColumnsWhenYouTubeRefusesThem() throws Exception {
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day,video"))
                .withQueryParam("metrics", containing("likes"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":400,\"message\":\"The query is not supported.\"}}")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day,video"))
                .withQueryParam("metrics", equalTo("views,estimatedMinutesWatched,subscribersGained"))
                .willReturn(okJson("""
                        {"columnHeaders":[{"name":"day"},{"name":"video"},{"name":"views"},{"name":"estimatedMinutesWatched"},
                          {"name":"subscribersGained"}],
                         "rows":[["%s","vid00000001",30,90,2]]}""".formatted(yesterday))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/v2/reports")).atPriority(1).withQueryParam("dimensions", equalTo("day,insightTrafficSourceType"))
                .withQueryParam("metrics", equalTo("views,estimatedMinutesWatched"))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"code\":400,\"message\":\"The query is not supported.\"}}")));
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        syncWorker.runOnce();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ?", String.class,
                accountId)).isEqualTo("SUCCEEDED");
        Map<String, Integer> rows = new java.util.HashMap<>();
        jdbcTemplate.query("""
                SELECT d.code, count(*) FROM content_metrics cm JOIN metric_definitions d ON d.id = cm.metric_definition_id
                JOIN content_items ci ON ci.id = cm.content_item_id WHERE ci.platform_account_id = ? GROUP BY d.code""",
                rs -> {
                    rows.put(rs.getString(1), rs.getInt(2));
                }, accountId);
        // Views, watch time and subscribers gained per video are read as before; the refused columns are left out.
        assertThat(rows).containsKey("youtube.video.period_views").doesNotContainKey("youtube.video.period_likes");
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/v2/reports")).withQueryParam("dimensions", equalTo("day,video"))
                .withQueryParam("metrics", equalTo("views,estimatedMinutesWatched,subscribersGained")));
        // Traffic sources: views only, as before.
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE d.code = 'youtube.views_by_traffic_source' AND m.platform_account_id = ?""", Integer.class, accountId))
                .isPositive();
    }

    @Test
    void refreshingStatisticsByHandReadsTheVideoListsWithoutAnalytics() throws Exception {
        Connected connected = connect();
        UUID accountId = addChannel(connected);
        String bearer = connected.session().bearer();
        syncWorker.runOnce();
        WIREMOCK.resetRequests();

        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/statistics/sync", accountId)
                        .header("Authorization", bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobType").value("CONTENT_METRICS"))
                .andExpect(jsonPath("$.trigger").value("MANUAL"));
        // A second request while the first one waits is refused, and another user cannot use the account.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/statistics/sync", accountId)
                        .header("Authorization", bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("sync-already-running"));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/statistics/sync", accountId)
                        .header("Authorization", registerAndLogin().bearer()))
                .andExpect(status().isNotFound());

        syncWorker.runOnce();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM sync_jobs WHERE platform_account_id = ? "
                + "ORDER BY created_at DESC LIMIT 1", String.class, accountId)).isEqualTo("SUCCEEDED");
        // A manual refresh reads the channel and its lists (new videos), never YouTube Analytics.
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/youtube/v3/channels")).withQueryParam("id", equalTo(CHANNEL_ID)));
        WIREMOCK.verify(getRequestedFor(urlPathEqualTo("/youtube/v3/playlistItems")).withQueryParam("playlistId",
                equalTo("UUSH" + UPLOADS.substring(2))));
        WIREMOCK.verify(0, getRequestedFor(urlPathEqualTo("/v2/reports")));
        assertThat(syncState(accountId)).containsKey("sync.contentListedAt")
                .containsEntry("youtube.channel.uploadsPlaylist", UPLOADS);
    }
}
