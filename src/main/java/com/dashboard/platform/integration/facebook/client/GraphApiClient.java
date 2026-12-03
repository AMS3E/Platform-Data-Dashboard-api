package com.dashboard.platform.integration.facebook.client;

import com.dashboard.platform.integration.facebook.config.FacebookProperties;
import com.dashboard.platform.integration.facebook.dto.GraphDtos;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.support.PlatformHttpErrors;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta Graph API client (version pinned in {@link FacebookProperties#apiVersion()}).
 * <p>
 * Tokens travel in the {@code Authorization} header, never in the URL, and every token-authenticated call carries
 * {@code appsecret_proof} (HMAC-SHA256 of the token keyed with the app secret) so a leaked token is useless without
 * the app secret. Transport errors are mapped without their cause because the underlying exception message can
 * contain the request URL.
 */
@Component
public class GraphApiClient {

    private static final String PLATFORM = "Facebook";
    private static final Set<Integer> RATE_LIMIT_CODES = Set.of(4, 17, 32, 613, 80001);
    private static final Set<Integer> REVOKED_SUBCODES = Set.of(458, 460, 492);

    /** Pause before the single in-place retry of a transient Graph error. */
    private static final Duration TRANSIENT_RETRY_DELAY = Duration.ofMillis(500);

    private final RestClient graph;
    private final FacebookProperties properties;
    private final JsonMapper jsonMapper;
    private final GraphUsageGuard usageGuard;

    public GraphApiClient(PlatformRestClientFactory factory, FacebookProperties properties, JsonMapper jsonMapper,
            GraphUsageGuard usageGuard) {
        this.graph = factory.create(properties.graphBaseUrl() + "/" + properties.apiVersion());
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.usageGuard = usageGuard;
    }

    /**
     * Server-side code exchange, as documented by Meta ({@code GET /oauth/access_token}). Only the URL path is
     * recorded or logged, and transport errors are mapped without their cause, so the secret never reaches logs.
     */
    public GraphDtos.TokenResponse exchangeCode(String code, String redirectUri) {
        return tokenRequest(b -> b.queryParam("client_id", properties.appId())
                .queryParam("client_secret", properties.appSecret()).queryParam("redirect_uri", redirectUri)
                .queryParam("code", code));
    }

    /** Short-lived user token → long-lived user token (about 60 days). */
    public GraphDtos.TokenResponse longLivedToken(SecretValue shortLived) {
        return tokenRequest(b -> b.queryParam("grant_type", "fb_exchange_token")
                .queryParam("client_id", properties.appId()).queryParam("client_secret", properties.appSecret())
                .queryParam("fb_exchange_token", shortLived.reveal()));
    }

    /**
     * Inspects a user token with the app access token ({@code app-id|app-secret}, sent in the Authorization header).
     * Meta takes the inspected token only as the {@code input_token} query parameter; the query string is never
     * recorded or logged (see {@code PlatformRestClientFactory}).
     */
    public GraphDtos.DebugToken debugToken(SecretValue inputToken) {
        SecretValue appToken = SecretValue.of(properties.appId() + "|" + properties.appSecret());
        return call(() -> {
            GraphDtos.DebugToken body = parse(graph.get()
                    .uri(b -> b.path("/debug_token").queryParam("input_token", inputToken.reveal()).build())
                    .header("Authorization", "Bearer " + appToken.reveal()).retrieve().body(String.class),
                    GraphDtos.DebugToken.class);
            if (body == null || body.data() == null) {
                throw new PlatformContractException("Facebook returned an empty token inspection.", null, null);
            }
            return body;
        });
    }

    public GraphDtos.Me me(SecretValue token) {
        return get(b -> b.path("/me").queryParam("fields", "id,name"), token, GraphDtos.Me.class);
    }

    public GraphDtos.PermissionList permissions(SecretValue token) {
        return get(b -> b.path("/me/permissions"), token, GraphDtos.PermissionList.class);
    }

    /** Removes the app's permissions for the user (Graph {@code DELETE /me/permissions}). */
    public void revokePermissions(SecretValue token) {
        call(() -> graph.delete().uri(b -> withProof(b.path("/me/permissions"), token).build())
                .header("Authorization", "Bearer " + token.reveal()).retrieve().toBodilessEntity());
    }

    /**
     * Pages the user can act on, with the user's tasks per Page and the Page's follower and like counts. Page tokens
     * are not requested here.
     */
    public GraphDtos.PageList myPages(SecretValue token, String after) {
        return get(b -> {
            b.path("/me/accounts").queryParam("fields", "id,name,username,picture,tasks,followers_count,fan_count")
                    .queryParam("limit", 100);
            if (after != null) {
                b.queryParam("after", after);
            }
            return b;
        }, token, GraphDtos.PageList.class);
    }

    /**
     * One Page read by its id with the person's token: a Page they shared in Facebook's dialog that {@code /me/accounts}
     * does not list (Pages managed through a business portfolio). {@code tasks} exists only on {@code /me/accounts}.
     */
    public GraphDtos.Page sharedPage(String pageId, SecretValue userToken) {
        return get(b -> b.path("/" + pageId).queryParam("fields", "id,name,username,picture,followers_count,fan_count"),
                userToken, GraphDtos.Page.class);
    }

    /** The Page access token for one Page the user manages. */
    public GraphDtos.Page pageToken(String pageId, SecretValue userToken) {
        return get(b -> b.path("/" + pageId).queryParam("fields", "id,access_token"), userToken, GraphDtos.Page.class);
    }

    public GraphDtos.Page pageFields(String pageId, SecretValue pageToken) {
        return collect(pageId, b -> b.path("/" + pageId).queryParam("fields", "id,name,followers_count,fan_count"),
                pageToken, GraphDtos.Page.class);
    }

    /**
     * Daily Page insights. For {@code period=day}, Graph returns one value per day from {@code since} up to the day
     * before {@code until}; the range may span at most 90 days.
     */
    public GraphDtos.InsightList pageInsights(String pageId, String metrics, String since, String until,
            SecretValue pageToken) {
        return collect(pageId, b -> b.path("/" + pageId + "/insights").queryParam("metric", metrics)
                .queryParam("period", "day").queryParam("since", since).queryParam("until", until), pageToken,
                GraphDtos.InsightList.class);
    }

    /** The newest daily values of one Page metric (Graph's default range: the last days available). */
    public GraphDtos.InsightList latestPageInsight(String pageId, String metric, SecretValue pageToken) {
        return collect(pageId, b -> b.path("/" + pageId + "/insights").queryParam("metric", metric)
                .queryParam("period", "day"), pageToken, GraphDtos.InsightList.class);
    }

    /**
     * Published Page posts, newest first. When {@code insightMetrics} is not null the lifetime post insights are
     * fetched in the same request through field expansion.
     */
    public GraphDtos.PostList posts(String pageId, String after, int limit, String insightMetrics, SecretValue pageToken) {
        return posts(pageId, after, limit, insightMetrics, true, pageToken);
    }

    /**
     * Like {@link #posts(String, String, int, String, SecretValue)}; {@code withComments=false} leaves out the comment
     * count, which Graph refuses (code 10) to apps without {@code pages_read_user_content} (seen on 2026-11-26).
     */
    public GraphDtos.PostList posts(String pageId, String after, int limit, String insightMetrics, boolean withComments,
            SecretValue pageToken) {
        String fields = "id,message,created_time,permalink_url,full_picture"
                + (withComments ? ",comments.summary(true).limit(0)" : "") + ",shares"
                + (insightMetrics == null ? "" : ",insights.metric(" + insightMetrics + ")");
        return collect(pageId, b -> {
            b.path("/" + pageId + "/posts").queryParam("fields", fields).queryParam("limit", limit);
            if (after != null) {
                b.queryParam("after", after);
            }
            return b;
        }, pageToken, GraphDtos.PostList.class);
    }

    public String appSecretProof(SecretValue token) {
        return hmacSha256Hex(properties.appSecret(), token.reveal());
    }

    /** Lower-case hex HMAC-SHA256 of {@code data} keyed with {@code key}. */
    public static String hmacSha256Hex(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private GraphDtos.TokenResponse tokenRequest(Function<UriBuilder, UriBuilder> params) {
        GraphDtos.TokenResponse response = call(() -> parse(graph.get()
                .uri(b -> params.apply(b.path("/oauth/access_token")).build())
                .retrieve().body(String.class), GraphDtos.TokenResponse.class));
        if (response == null || response.accessToken() == null) {
            throw new PlatformContractException("Facebook did not return an access token.", null, null);
        }
        return response;
    }

    private <T> T get(Function<UriBuilder, UriBuilder> uri, SecretValue token, Class<T> type) {
        return retryingGet(uri, token, type, null, false);
    }

    /** A collection request for one Page: paused while Meta reports high usage (see {@link GraphUsageGuard}). */
    private <T> T collect(String pageId, Function<UriBuilder, UriBuilder> uri, SecretValue token, Class<T> type) {
        return retryingGet(uri, token, type, pageId, true);
    }

    /** One transient Graph error (code 1 or 2, HTTP 5xx, no connection) is retried once in place. */
    private <T> T retryingGet(Function<UriBuilder, UriBuilder> uri, SecretValue token, Class<T> type, String pageId,
            boolean guarded) {
        if (guarded) {
            usageGuard.check(pageId);
        }
        try {
            return getOnce(uri, token, type, pageId);
        } catch (PlatformUnavailableException e) {
            try {
                Thread.sleep(TRANSIENT_RETRY_DELAY);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw e;
            }
            if (guarded) {
                usageGuard.check(pageId);
            }
            return getOnce(uri, token, type, pageId);
        }
    }

    private <T> T getOnce(Function<UriBuilder, UriBuilder> uri, SecretValue token, Class<T> type, String pageId) {
        return call(() -> {
            ResponseEntity<String> response = graph.get().uri(b -> withProof(uri.apply(b), token).build())
                    .header("Authorization", "Bearer " + token.reveal()).retrieve().toEntity(String.class);
            usageGuard.record(response.getHeaders(), pageId);
            T body = parse(response.getBody(), type);
            if (body == null) {
                throw new PlatformContractException("Facebook returned an empty response.", null, null);
            }
            return body;
        }, pageId);
    }

    /**
     * Graph sends most JSON as {@code text/javascript; charset=UTF-8} (only some token responses say
     * {@code application/json}), which the JSON message converter refuses. Bodies are therefore read as text and
     * parsed here with the application's JsonMapper, whatever the content type. Null for an empty body.
     */
    private <T> T parse(String body, Class<T> type) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return jsonMapper.readValue(body, type);
        } catch (RuntimeException e) {
            throw new PlatformContractException("Facebook returned a response that is not valid JSON.", null, null);
        }
    }

    private UriBuilder withProof(UriBuilder builder, SecretValue token) {
        return builder.queryParam("appsecret_proof", appSecretProof(token));
    }

    private <T> T call(Supplier<T> request) {
        return call(request, null);
    }

    private <T> T call(Supplier<T> request, String pageId) {
        try {
            return request.get();
        } catch (PlatformApiException e) {
            throw e;
        } catch (RestClientResponseException e) {
            usageGuard.record(e.getResponseHeaders(), pageId);
            throw mapError(e);
        } catch (RestClientException e) {
            throw new PlatformUnavailableException("Facebook could not be reached.", null, null);
        }
    }

    /**
     * Maps Graph errors (developers.facebook.com/docs/graph-api/guides/error-handling): 190/102 invalid token,
     * 10 and 200-299 permissions, 4/17/32/613/80001 throttling, 1/2 transient, anything else a rejected request.
     */
    PlatformApiException mapError(RestClientResponseException e) {
        GraphDtos.GraphError.Body error = null;
        try {
            GraphDtos.GraphError parsed = jsonMapper.readValue(e.getResponseBodyAsString(), GraphDtos.GraphError.class);
            error = parsed == null ? null : parsed.error();
        } catch (RuntimeException ignored) {
            // not a Graph error body
        }
        if (error == null || error.code() == null) {
            return PlatformHttpErrors.fromStatus(PLATFORM, e.getStatusCode().value(), PlatformHttpErrors.retryAfter(e),
                    null, null);
        }
        int code = error.code();
        String platformCode = error.errorSubcode() == null ? String.valueOf(code) : code + "/" + error.errorSubcode();
        if (code == 190 || code == 102) {
            boolean revoked = error.errorSubcode() != null && REVOKED_SUBCODES.contains(error.errorSubcode());
            return new TokenInvalidException("Facebook rejected the authorization (code " + platformCode + ").", revoked,
                    platformCode, null);
        }
        if (code == 10 || (code >= 200 && code <= 299)) {
            return new InsufficientPermissionException("Facebook denied access: a required permission or Page task is missing.",
                    platformCode, null);
        }
        if (RATE_LIMIT_CODES.contains(code)) {
            return new RateLimitedException("Facebook rate limit reached.", businessUseCaseRetry(e), platformCode);
        }
        if (code == 1 || code == 2) {
            return new PlatformUnavailableException("Facebook is temporarily unavailable.", platformCode, null);
        }
        return new PlatformContractException("Facebook rejected the request (code " + platformCode + ").", platformCode, null);
    }

    /** Reads {@code estimated_time_to_regain_access} (minutes) from X-Business-Use-Case-Usage when present. */
    private Duration businessUseCaseRetry(RestClientResponseException e) {
        String header = e.getResponseHeaders() == null ? null : e.getResponseHeaders().getFirst("X-Business-Use-Case-Usage");
        if (header != null) {
            try {
                JsonNode usage = jsonMapper.readTree(header);
                long minutes = 0;
                for (JsonNode entries : usage) {
                    for (JsonNode entry : entries) {
                        minutes = Math.max(minutes, entry.path("estimated_time_to_regain_access").asLong(0));
                    }
                }
                if (minutes > 0) {
                    return Duration.ofMinutes(minutes);
                }
            } catch (RuntimeException ignored) {
                // fall back to Retry-After / default
            }
        }
        Duration retryAfter = PlatformHttpErrors.retryAfter(e);
        return retryAfter != null ? retryAfter : Duration.ofMinutes(5);
    }
}
