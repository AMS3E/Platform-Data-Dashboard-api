package com.dashboard.platform.integration.youtube.client;

import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import com.dashboard.platform.integration.support.google.GoogleApiErrors;
import com.dashboard.platform.integration.youtube.config.YouTubeProperties;
import com.dashboard.platform.integration.youtube.dto.YouTubeAnalyticsReport;
import com.dashboard.platform.integration.youtube.dto.YouTubeChannelListResponse;
import com.dashboard.platform.integration.youtube.dto.YouTubePlaylistItemListResponse;
import com.dashboard.platform.integration.youtube.dto.YouTubeReportList;
import com.dashboard.platform.integration.youtube.dto.YouTubeReportingJobList;
import com.dashboard.platform.integration.youtube.dto.YouTubeVideoListResponse;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP client for YouTube Data API v3, YouTube Analytics API v2 and YouTube Reporting API v1. Requests either use
 * the API key (public data) or the owner's Bearer token (authorized data). Quota cost: 1 unit per
 * channels/playlistItems/videos list call.
 */
@lombok.extern.slf4j.Slf4j
@Component
public class YouTubeApiClient {

    private static final String PLATFORM = "YouTube";

    private final RestClient dataApi;
    private final RestClient analyticsApi;
    private final RestClient reportingApi;
    private final YouTubeProperties properties;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public YouTubeApiClient(PlatformRestClientFactory factory, YouTubeProperties properties, JsonMapper jsonMapper,
            Clock clock) {
        this.dataApi = factory.create(properties.dataApiBaseUrl());
        this.analyticsApi = factory.create(properties.analyticsApiBaseUrl());
        this.reportingApi = factory.create(properties.reportingApiBaseUrl());
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** channels.list by id (API key or token). */
    public YouTubeChannelListResponse channelsById(String channelId, SecretValue token) {
        return call(() -> get(dataApi, b -> b.path("/channels").queryParam("part", "snippet,statistics,contentDetails")
                .queryParam("id", channelId), token, YouTubeChannelListResponse.class));
    }

    /** channels.list by handle (public, API key). */
    public YouTubeChannelListResponse channelsByHandle(String handle) {
        return call(() -> get(dataApi, b -> b.path("/channels").queryParam("part", "snippet,statistics,contentDetails")
                .queryParam("forHandle", handle), null, YouTubeChannelListResponse.class));
    }

    /** channels.list?mine=true: channels owned by the authorizing Google account. */
    public YouTubeChannelListResponse myChannels(SecretValue token) {
        return call(() -> get(dataApi, b -> b.path("/channels").queryParam("part", "snippet,statistics,contentDetails")
                .queryParam("mine", "true").queryParam("maxResults", 50), token, YouTubeChannelListResponse.class));
    }

    public YouTubePlaylistItemListResponse playlistItems(String playlistId, String pageToken, SecretValue token) {
        return call(() -> get(dataApi, b -> {
            b.path("/playlistItems").queryParam("part", "contentDetails").queryParam("playlistId", playlistId)
                    .queryParam("maxResults", 50);
            if (pageToken != null) {
                b.queryParam("pageToken", pageToken);
            }
            return b;
        }, token, YouTubePlaylistItemListResponse.class));
    }

    /** videos.list for up to 50 ids: 1 quota unit whatever parts are asked for. */
    public YouTubeVideoListResponse videos(List<String> videoIds, SecretValue token) {
        return call(() -> get(dataApi, b -> b.path("/videos")
                .queryParam("part", "snippet,statistics,contentDetails,status,liveStreamingDetails")
                .queryParam("id", String.join(",", videoIds)).queryParam("maxResults", 50), token,
                YouTubeVideoListResponse.class));
    }

    /**
     * reports.query for one channel, sorted by the first dimension; {@code dimensions} may be null for a range
     * total.
     */
    public YouTubeAnalyticsReport report(String channelId, LocalDate from, LocalDate to, String metrics,
            String dimensions, SecretValue token) {
        return query(channelId, from, to, metrics, dimensions, null,
                dimensions == null ? null : dimensions.split(",")[0], null, token);
    }

    /**
     * reports.query with every option: {@code filters} such as {@code video==id1,id2} (up to 500 ids), a
     * {@code sort} such as {@code -views}, and {@code maxResults} (required by top-N reports such as cities).
     * Null options are left out.
     */
    public YouTubeAnalyticsReport query(String channelId, LocalDate from, LocalDate to, String metrics,
            String dimensions, String filters, String sort, Integer maxResults, SecretValue token) {
        LocalDate youTubeToday = LocalDate.now(clock.withZone(REPORTING_ZONE));
        LocalDate end = to.isAfter(youTubeToday) && futureEndRefused.get() ? youTubeToday : to;
        if (end.isBefore(from)) {
            // Only days YouTube has not started: nothing can exist yet.
            return new YouTubeAnalyticsReport(List.of(), List.of());
        }
        try {
            return reportsQuery(channelId, from, end, metrics, dimensions, filters, sort, maxResults, token);
        } catch (PlatformContractException e) {
            if (!end.isAfter(youTubeToday) || youTubeToday.isBefore(from)) {
                throw e;
            }
            // Ranges may end on a day YouTube has not started yet (decision #67). Should YouTube refuse that, the request
            // is repeated up to its own today; the refusal is remembered only when the repeated request works, so a
            // request refused for another reason is not mistaken for it.
            YouTubeAnalyticsReport report = reportsQuery(channelId, from, youTubeToday, metrics, dimensions, filters,
                    sort, maxResults, token);
            if (futureEndRefused.compareAndSet(false, true)) {
                log.info("YouTube Analytics refused an end date after {} (Pacific Time); requests now end there: {}",
                        youTubeToday, e.getMessage());
            }
            return report;
        }
    }

    /** True once YouTube refused an end date after its own today; later requests then end on that day. */
    private final java.util.concurrent.atomic.AtomicBoolean futureEndRefused =
            new java.util.concurrent.atomic.AtomicBoolean();

    /** YouTube Analytics days follow Pacific Time. */
    private static final java.time.ZoneId REPORTING_ZONE = java.time.ZoneId.of("America/Los_Angeles");

    private YouTubeAnalyticsReport reportsQuery(String channelId, LocalDate from, LocalDate to, String metrics,
            String dimensions, String filters, String sort, Integer maxResults, SecretValue token) {
        return call(() -> analyticsApi.get().uri(b -> {
                    b.path("/reports").queryParam("ids", "channel==" + channelId)
                            .queryParam("startDate", from.toString()).queryParam("endDate", to.toString())
                            .queryParam("metrics", metrics);
                    if (dimensions != null) {
                        b.queryParam("dimensions", dimensions);
                    }
                    if (filters != null) {
                        b.queryParam("filters", filters);
                    }
                    if (sort != null) {
                        b.queryParam("sort", sort);
                    }
                    if (maxResults != null) {
                        b.queryParam("maxResults", maxResults);
                    }
                    return b.build();
                })
                .header("Authorization", "Bearer " + token.reveal())
                .retrieve().body(YouTubeAnalyticsReport.class));
    }

    // ---- YouTube Reporting API (bulk daily reports) -------------------------------------------------------------

    /** jobs.list: report jobs of the authorizing channel. */
    public YouTubeReportingJobList reportingJobs(String pageToken, SecretValue token) {
        return call(() -> reportingApi.get().uri(b -> {
                    b.path("/jobs");
                    if (pageToken != null) {
                        b.queryParam("pageToken", pageToken);
                    }
                    return b.build();
                })
                .header("Authorization", "Bearer " + token.reveal())
                .retrieve().body(YouTubeReportingJobList.class));
    }

    /** jobs.create: YouTube then generates one report per day, starting about two days later. */
    public YouTubeReportingJobList.Job createReportingJob(String reportTypeId, String name, SecretValue token) {
        return call(() -> reportingApi.post().uri("/jobs")
                .header("Authorization", "Bearer " + token.reveal())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reportTypeId", reportTypeId, "name", name))
                .retrieve().body(YouTubeReportingJobList.Job.class));
    }

    /** jobs.reports.list: generated reports of a job, optionally only those created after {@code createdAfter}. */
    public YouTubeReportList reports(String jobId, Instant createdAfter, String pageToken, SecretValue token) {
        return call(() -> reportingApi.get().uri(b -> {
                    b.path("/jobs/{jobId}/reports");
                    if (createdAfter != null) {
                        b.queryParam("createdAfter", createdAfter.toString());
                    }
                    if (pageToken != null) {
                        b.queryParam("pageToken", pageToken);
                    }
                    return b.build(jobId);
                })
                .header("Authorization", "Bearer " + token.reveal())
                .retrieve().body(YouTubeReportList.class));
    }

    /**
     * Downloads one report (CSV). The URL comes from YouTube's response; the token is only sent to the Reporting
     * API's own host.
     */
    public String downloadReport(String downloadUrl, SecretValue token) {
        URI target = URI.create(downloadUrl);
        URI base = URI.create(properties.reportingApiBaseUrl());
        if (target.getScheme() == null || !base.getScheme().equalsIgnoreCase(target.getScheme())
                || target.getHost() == null || !base.getHost().equalsIgnoreCase(target.getHost())
                || base.getPort() != target.getPort()) {
            throw new PlatformContractException("YouTube returned a report download URL on an unexpected host.",
                    "unexpectedDownloadHost", null);
        }
        String body = call(() -> reportingApi.get().uri(target)
                .header("Authorization", "Bearer " + token.reveal())
                .retrieve().body(String.class));
        return body == null ? "" : body;
    }

    private <T> T get(RestClient client, Function<UriBuilder, UriBuilder> uri, SecretValue token, Class<T> type) {
        RestClient.RequestHeadersSpec<?> spec;
        if (token != null) {
            spec = client.get().uri(b -> uri.apply(b).build()).header("Authorization", "Bearer " + token.reveal());
        } else {
            spec = client.get().uri(b -> uri.apply(b).queryParam("key", properties.apiKey()).build());
        }
        T body = spec.retrieve().body(type);
        if (body == null) {
            throw new PlatformContractException("YouTube returned an empty response.", null, null);
        }
        return body;
    }

    private <T> T call(java.util.function.Supplier<T> request) {
        try {
            return request.get();
        } catch (PlatformApiException e) {
            throw e;
        } catch (RestClientException e) {
            throw GoogleApiErrors.map(PLATFORM, e, jsonMapper, clock);
        }
    }
}
