package com.dashboard.platform.ga4report;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dashboard.platform.support.AbstractIntegrationTest;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * GA4 report hub endpoints against WireMock stand-ins for Google OAuth, the Admin API v1beta and the Data API
 * v1beta (metadata, batchRunReports, runRealtimeReport). No real Google account or property is used.
 */
class Ga4ReportFlowTest extends AbstractIntegrationTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    static final String PROPERTY = "468858965";
    static final String DATA = "/data/v1beta/properties/" + PROPERTY;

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

    @BeforeEach
    void stubGoogle() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post(urlPathEqualTo("/token")).withRequestBody(containing("grant_type=authorization_code"))
                .willReturn(okJson("""
                        {"access_token":"ya29.ga-access","expires_in":3599,"refresh_token":"1//ga-refresh",
                         "scope":"openid email https://www.googleapis.com/auth/analytics.readonly","token_type":"Bearer"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/userinfo")).willReturn(okJson("""
                {"sub":"google-sub-ga-reports","email":"analyst@example.com"}""")));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/accountSummaries")).willReturn(okJson("""
                {"accountSummaries":[{"name":"accountSummaries/225641388","account":"accounts/225641388","displayName":"AMS",
                  "propertySummaries":[{"property":"properties/%s","displayName":"ams.com.kh - GA4",
                    "propertyType":"PROPERTY_TYPE_ORDINARY","parent":"accounts/225641388"}]}]}""".formatted(PROPERTY))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/properties/" + PROPERTY)).willReturn(okJson("""
                {"name":"properties/%s","displayName":"ams.com.kh - GA4","timeZone":"Asia/Phnom_Penh","currencyCode":"USD"}"""
                .formatted(PROPERTY))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/properties/" + PROPERTY + "/dataStreams")).willReturn(okJson("""
                {"dataStreams":[{"name":"properties/%s/dataStreams/1","type":"WEB_DATA_STREAM","displayName":"ams.com.kh",
                  "webStreamData":{"measurementId":"G-TEST","defaultUri":"https://ams.com.kh"}}]}""".formatted(PROPERTY))));
        WIREMOCK.stubFor(get(urlPathEqualTo("/admin/v1beta/properties/" + PROPERTY + "/keyEvents")).willReturn(okJson("""
                {"keyEvents":[{"name":"properties/%s/keyEvents/1","eventName":"form_submit","custom":true}]}""".formatted(PROPERTY))));
        WIREMOCK.stubFor(get(urlPathEqualTo(DATA + "/metadata")).willReturn(okJson("""
                {"dimensions":[
                   {"apiName":"date","uiName":"Date","category":"Time"},
                   {"apiName":"country","uiName":"Country","category":"Geography"},
                   {"apiName":"userAgeBracket","uiName":"Age","category":"Demographics"},
                   {"apiName":"customEvent:article_type","uiName":"Article type","category":"Custom","customDefinition":true}],
                 "metrics":[
                   {"apiName":"activeUsers","uiName":"Active users","type":"TYPE_INTEGER"},
                   {"apiName":"sessions","uiName":"Sessions","type":"TYPE_INTEGER"},
                   {"apiName":"totalUsers","uiName":"Total users","type":"TYPE_INTEGER"},
                   {"apiName":"keyEvents","uiName":"Key events","type":"TYPE_FLOAT"},
                   {"apiName":"ecommercePurchases","uiName":"Ecommerce purchases","type":"TYPE_INTEGER"},
                   {"apiName":"purchaseRevenue","uiName":"Purchase revenue","type":"TYPE_CURRENCY"}]}""")));
        // Availability: users and key events but no ecommerce; age brackets only "unknown" (no Google signals).
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].metrics[0].name", equalTo("totalUsers")))
                .willReturn(okJson("""
                        {"reports":[
                          {"metricHeaders":[{"name":"totalUsers"},{"name":"ecommercePurchases"},{"name":"purchaseRevenue"},{"name":"keyEvents"}],
                           "rows":[{"metricValues":[{"value":"854988"},{"value":"0"},{"value":"0"},{"value":"4729"}]}],"rowCount":1},
                          {"dimensionHeaders":[{"name":"userAgeBracket"}],"metricHeaders":[{"name":"activeUsers"}],
                           "rows":[{"dimensionValues":[{"value":"unknown"}],"metricValues":[{"value":"854000"}]}],"rowCount":1,
                           "metadata":{"subjectToThresholding":true}}]}""")));
    }

    record Property(String bearer, UUID accountId) {
    }

    Property connectProperty() throws Exception {
        Session session = registerAndLogin();
        MvcResult start = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/google-analytics/connect")
                        .header("Authorization", session.bearer()))
                .andExpect(status().isOk()).andReturn();
        String url = JsonPath.read(start.getResponse().getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
        Cookie binding = start.getResponse().getCookie("pdd_oauth_binding");
        MvcResult callback = mockMvc.perform(MockMvcRequestBuilders.get("/api/integrations/google-analytics/callback")
                        .param("state", state).param("code", "ga-auth-code").cookie(binding))
                .andExpect(status().isFound()).andReturn();
        UUID connectionId = UUID.fromString(callback.getResponse().getHeader("Location")
                .replaceAll(".*/connections/([^/]+)/select.*", "$1"));
        MvcResult selected = mockMvc.perform(MockMvcRequestBuilders.post("/api/platform-connections/{id}/accounts/select", connectionId)
                        .header("Authorization", session.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalAccountIds\":[\"" + PROPERTY + "\"]}"))
                .andExpect(status().isCreated()).andReturn();
        return new Property(session.bearer(),
                UUID.fromString(JsonPath.read(selected.getResponse().getContentAsString(), "$.results[0].accountId")));
    }

    @Test
    void catalogListsStreamsKeyEventsFieldsAndWhichReportsHaveData() throws Exception {
        Property property = connectProperty();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/catalog", property.accountId())
                        .header("Authorization", property.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(PROPERTY))
                .andExpect(jsonPath("$.timeZone").value("Asia/Phnom_Penh"))
                .andExpect(jsonPath("$.streams[0].type").value("WEB_DATA_STREAM"))
                .andExpect(jsonPath("$.streams[0].target").value("https://ams.com.kh"))
                .andExpect(jsonPath("$.keyEvents[0]").value("form_submit"))
                .andExpect(jsonPath("$.dimensions[3].apiName").value("customEvent:article_type"))
                .andExpect(jsonPath("$.dimensions[3].custom").value(true))
                .andExpect(jsonPath("$.metrics[5].type").value("TYPE_CURRENCY"))
                .andExpect(jsonPath("$.availability.users").value(true))
                .andExpect(jsonPath("$.availability.ecommerce").value(false))
                .andExpect(jsonPath("$.availability.keyEvents").value(true))
                .andExpect(jsonPath("$.availability.demographics").value(false));
    }

    @Test
    void aReportComparesTheRowsOfThePageWithThePreviousRangeAndIsCached() throws Exception {
        Property property = connectProperty();
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dimensions[0].name", equalTo("country")))
                .withRequestBody(matchingJsonPath("$.requests[0].dateRanges[0].startDate", equalTo("2026-11-01")))
                .willReturn(okJson("""
                        {"reports":[{"dimensionHeaders":[{"name":"country"}],
                          "metricHeaders":[{"name":"activeUsers","type":"TYPE_INTEGER"},{"name":"sessions","type":"TYPE_INTEGER"}],
                          "rows":[{"dimensionValues":[{"value":"Cambodia"}],"metricValues":[{"value":"900"},{"value":"1000"}]},
                                  {"dimensionValues":[{"value":"Thailand"}],"metricValues":[{"value":"120"},{"value":"130"}]}],
                          "totals":[{"dimensionValues":[{"value":"RESERVED_TOTAL"}],"metricValues":[{"value":"1100"},{"value":"1200"}]}],
                          "rowCount":25,"metadata":{"currencyCode":"USD"}}]}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dateRanges[0].startDate", equalTo("2026-10-02")))
                .willReturn(okJson("""
                        {"reports":[{"dimensionHeaders":[{"name":"country"}],
                          "metricHeaders":[{"name":"activeUsers","type":"TYPE_INTEGER"},{"name":"sessions","type":"TYPE_INTEGER"}],
                          "rows":[{"dimensionValues":[{"value":"Cambodia"}],"metricValues":[{"value":"800"},{"value":"900"}]},
                                  {"dimensionValues":[{"value":"Thailand"}],"metricValues":[{"value":"100"},{"value":"110"}]}],
                          "totals":[{"dimensionValues":[{"value":"RESERVED_TOTAL"}],"metricValues":[{"value":"900"},{"value":"1010"}]}],
                          "rowCount":2},
                          {"metricHeaders":[{"name":"activeUsers","type":"TYPE_INTEGER"},{"name":"sessions","type":"TYPE_INTEGER"}],
                          "rows":[{"metricValues":[{"value":"1000"},{"value":"1100"}]}],"rowCount":1}]}""")));
        String body = """
                {"reports":[{"dimensions":["country"],"metrics":["activeUsers","sessions"],
                  "from":"2026-11-01","to":"2026-11-30","compareFrom":"2026-10-02","compareTo":"2026-10-31",
                  "filters":[{"field":"country","operator":"EXACT","values":["(not set)"],"exclude":true}],"limit":2}]}""";
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/ga4/reports", property.accountId())
                            .header("Authorization", property.bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reports[0].dimensions[0]").value("country"))
                    .andExpect(jsonPath("$.reports[0].metrics[1].name").value("sessions"))
                    .andExpect(jsonPath("$.reports[0].current.rows[0].dimensionValues[0]").value("Cambodia"))
                    .andExpect(jsonPath("$.reports[0].current.rows[0].metricValues[0]").value(900))
                    .andExpect(jsonPath("$.reports[0].current.totals[0]").value(1100))
                    .andExpect(jsonPath("$.reports[0].current.rowCount").value(25))
                    .andExpect(jsonPath("$.reports[0].previous.from").value("2026-10-02"))
                    .andExpect(jsonPath("$.reports[0].previous.rows[1].metricValues[1]").value(110))
                    // The comparison range's own totals (every country), not the sum of the two compared rows.
                    .andExpect(jsonPath("$.reports[0].previous.totals[0]").value(1000))
                    .andExpect(jsonPath("$.reports[0].previous.totals[1]").value(1100))
                    .andExpect(jsonPath("$.reports[0].currencyCode").value("USD"));
        }
        // The previous range asked only for the two countries of the page, keeping the exclusion.
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dateRanges[0].startDate", equalTo("2026-10-02")))
                .withRequestBody(matchingJsonPath("$.requests[0].dimensionFilter.andGroup.expressions[0].notExpression.filter.fieldName", equalTo("country")))
                .withRequestBody(matchingJsonPath("$.requests[0].dimensionFilter.andGroup.expressions[1].filter.inListFilter.values[1]", equalTo("Thailand")))
                // …and for the previous range's totals: no dimensions, the same exclusion.
                .withRequestBody(matchingJsonPath("$.requests[1].dateRanges[0].startDate", equalTo("2026-10-02")))
                .withRequestBody(matchingJsonPath("$.requests[1].dimensionFilter.notExpression.filter.fieldName", equalTo("country"))));
        // The second request came from the cache.
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dateRanges[0].startDate", equalTo("2026-11-01"))));
    }

    @Test
    void unknownFieldsAndGoogleRejectionsAreExplained() throws Exception {
        Property property = connectProperty();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/ga4/reports", property.accountId())
                        .header("Authorization", property.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reports\":[{\"dimensions\":[\"browserSize\"],\"metrics\":[\"activeUsers\"],\"from\":\"2026-11-01\",\"to\":\"2026-11-30\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ga4-report-invalid"))
                .andExpect(jsonPath("$.detail").value("This property has no dimension \"browserSize\"."));
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dimensions[0].name", equalTo("customEvent:article_type")))
                .willReturn(aResponse().withStatus(400).withHeader("Content-Type", "application/json").withBody("""
                        {"error":{"code":400,"status":"INVALID_ARGUMENT",
                          "message":"Please remove customEvent:article_type to make the request compatible."}}""")));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/ga4/reports", property.accountId())
                        .header("Authorization", property.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reports\":[{\"dimensions\":[\"customEvent:article_type\"],\"metrics\":[\"activeUsers\"],\"from\":\"2026-11-01\",\"to\":\"2026-11-30\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ga4-report-invalid"))
                .andExpect(jsonPath("$.detail").value("Google Analytics rejected the request: Please remove customEvent:article_type to make the request compatible."));
    }

    @Test
    void aFilterWithoutExcludeKeepsTheMatchingRows() throws Exception {
        Property property = connectProperty();
        WIREMOCK.stubFor(post(urlPathEqualTo(DATA + ":batchRunReports"))
                .withRequestBody(matchingJsonPath("$.requests[0].dimensionFilter.filter.inListFilter.values[0]", equalTo("Cambodia")))
                .willReturn(okJson("""
                        {"reports":[{"dimensionHeaders":[{"name":"country"}],"metricHeaders":[{"name":"activeUsers","type":"TYPE_INTEGER"}],
                          "rows":[{"dimensionValues":[{"value":"Cambodia"}],"metricValues":[{"value":"900"}]}],"rowCount":1}]}""")));
        // "exclude" is optional: the key events report of the dashboard sends only field, operator and values.
        mockMvc.perform(MockMvcRequestBuilders.post("/api/accounts/{id}/ga4/reports", property.accountId())
                        .header("Authorization", property.bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reports":[{"dimensions":["country"],"metrics":["activeUsers"],"from":"2026-11-01","to":"2026-11-30",
                                  "filters":[{"field":"country","operator":"IN_LIST","values":["Cambodia"]}]}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reports[0].current.rows[0].dimensionValues[0]").value("Cambodia"));
    }

    @Test
    void realtimeShowsTheLastThirtyMinutesAndOtherUsersCannotReadIt() throws Exception {
        Property property = connectProperty();
        String rt = DATA + ":runRealtimeReport";
        WIREMOCK.stubFor(post(urlPathEqualTo(rt)).willReturn(okJson("""
                {"metricHeaders":[{"name":"activeUsers"},{"name":"screenPageViews"},{"name":"eventCount"},{"name":"keyEvents"}],
                 "rows":[{"metricValues":[{"value":"42"},{"value":"80"},{"value":"300"},{"value":"2"}]}],"rowCount":1}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo(rt)).withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("minutesAgo")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"minutesAgo"}],"metricHeaders":[{"name":"activeUsers"}],
                         "rows":[{"dimensionValues":[{"value":"00"}],"metricValues":[{"value":"9"}]},
                                 {"dimensionValues":[{"value":"01"}],"metricValues":[{"value":"7"}]}],"rowCount":2}""")));
        WIREMOCK.stubFor(post(urlPathEqualTo(rt)).withRequestBody(matchingJsonPath("$.dimensions[0].name", equalTo("country")))
                .willReturn(okJson("""
                        {"dimensionHeaders":[{"name":"country"}],"metricHeaders":[{"name":"activeUsers"}],
                         "rows":[{"dimensionValues":[{"value":"Cambodia"}],"metricValues":[{"value":"38"}]}],"rowCount":1}""")));
        // Active users in the last 5 minutes: a report of minutes 0–4.
        WIREMOCK.stubFor(post(urlPathEqualTo(rt)).withRequestBody(matchingJsonPath("$.minuteRanges[0].startMinutesAgo", equalTo("4")))
                .willReturn(okJson("""
                        {"metricHeaders":[{"name":"activeUsers"}],"rows":[{"metricValues":[{"value":"11"}]}],"rowCount":1}""")));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/realtime", property.accountId())
                        .header("Authorization", property.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.activeUsers").value(42))
                .andExpect(jsonPath("$.totals.activeUsersLast5Minutes").value(11))
                .andExpect(jsonPath("$.perMinute[1].minutesAgo").value(1))
                .andExpect(jsonPath("$.breakdowns[0].key").value("countries"))
                .andExpect(jsonPath("$.breakdowns[0].rows[0].value").value("Cambodia"))
                // Cambodia's active users per minute (the card's small chart): a per-minute report filtered to it.
                .andExpect(jsonPath("$.breakdowns[0].topMetric").value("activeUsers"))
                .andExpect(jsonPath("$.breakdowns[0].topPerMinute[0].minutesAgo").value(0));
        // Eight realtime requests (totals, last 5 minutes, per minute, countries, audiences, pages, events, key events),
        // and one per card that has a first item (here only countries: Cambodia per minute).
        assertThat(WIREMOCK.findAll(postRequestedFor(urlPathEqualTo(rt)))).hasSize(9);
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(rt))
                .withRequestBody(matchingJsonPath("$.dimensionFilter.filter.stringFilter.value", equalTo("Cambodia"))));
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo(rt))
                .withRequestBody(matchingJsonPath("$.minuteRanges[0].endMinutesAgo", equalTo("0"))));
        // A user property must be a registered user-scoped custom dimension (realtime reports no event-scoped ones).
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/realtime", property.accountId())
                        .param("userProperty", "customEvent:article_type").header("Authorization", property.bearer()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ga4-report-invalid"));
        // "Active users by" takes the dimensions realtime has: no traffic sources.
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/realtime", property.accountId())
                        .param("breakdown", "firstUserSource").header("Authorization", property.bearer()))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/realtime", property.accountId())
                        .param("breakdown", "city").header("Authorization", property.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.breakdowns[1].key").value("user"))
                .andExpect(jsonPath("$.breakdowns[1].dimension").value("city"));

        Session other = registerAndLogin();
        mockMvc.perform(MockMvcRequestBuilders.get("/api/accounts/{id}/ga4/realtime", property.accountId())
                        .header("Authorization", other.bearer()))
                .andExpect(status().isNotFound());
    }
}
