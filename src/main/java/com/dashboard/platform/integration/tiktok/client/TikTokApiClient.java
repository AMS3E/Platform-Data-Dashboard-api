package com.dashboard.platform.integration.tiktok.client;

import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.support.PlatformHttpErrors;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import com.dashboard.platform.integration.tiktok.config.TikTokProperties;
import com.dashboard.platform.integration.tiktok.dto.TikTokDtos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/**
 * TikTok Login Kit (OAuth v2) and Display API (v2) client on {@code open.tiktokapis.com}.
 * <ul>
 * <li>OAuth calls are form-encoded POSTs with the client key and secret in the body, never in a URL.</li>
 * <li>API calls send the user token as {@code Authorization: Bearer}.</li>
 * <li>Bodies are read as text and parsed here, whatever content type TikTok labels them with, so that an error body
 * is never lost to a message-converter exception.</li>
 * </ul>
 * OAuth errors are {@code {error, error_description, log_id}}; API errors are an {@code error} object (or, as some
 * pages document it, flat fields) whose {@code code} is {@code "ok"} on success.
 */
@Slf4j
@Component
public class TikTokApiClient {

    private static final String PLATFORM = "TikTok";
    static final String TOKEN_PATH = "/v2/oauth/token/";
    static final String REVOKE_PATH = "/v2/oauth/revoke/";
    static final String USER_INFO_PATH = "/v2/user/info/";
    static final String VIDEO_LIST_PATH = "/v2/video/list/";
    static final String VIDEO_QUERY_PATH = "/v2/video/query/";
    /** TikTok's limits: 20 videos per list page and per query. */
    public static final int MAX_PAGE_SIZE = 20;

    private final RestClient api;
    private final TikTokProperties properties;
    private final JsonMapper jsonMapper;

    public TikTokApiClient(PlatformRestClientFactory factory, TikTokProperties properties, JsonMapper jsonMapper) {
        this.api = factory.create(properties.apiBaseUrl());
        this.properties = properties;
        this.jsonMapper = jsonMapper;
    }

    // ---- OAuth -------------------------------------------------------------------------------------------------

    /**
     * Authorization code (already URL-decoded by the callback) → user access and refresh token. The PKCE verifier is
     * sent when the consent URL carried a challenge.
     */
    public TikTokDtos.Token exchangeCode(String code, String redirectUri, SecretValue codeVerifier) {
        MultiValueMap<String, String> form = clientForm();
        form.add("code", code);
        form.add("grant_type", "authorization_code");
        form.add("redirect_uri", redirectUri);
        if (codeVerifier != null) {
            form.add("code_verifier", codeVerifier.reveal());
        }
        return token(form);
    }

    /** TikTok rotates refresh tokens: the previous one stops working once the answer is issued. */
    public TikTokDtos.Token refresh(SecretValue refreshToken) {
        MultiValueMap<String, String> form = clientForm();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken.reveal());
        return token(form);
    }

    public void revoke(SecretValue accessToken) {
        MultiValueMap<String, String> form = clientForm();
        form.add("token", accessToken.reveal());
        Answer answer = send(c -> c.post().uri(REVOKE_PATH).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON).body(form));
        Map<String, Object> body = parse(answer);
        throwIfOAuthError(answer, body);
    }

    // ---- Display API -------------------------------------------------------------------------------------------

    /** The authorized user's profile; only fields covered by the granted scopes may be asked for. */
    public TikTokDtos.User userInfo(Collection<String> fields, SecretValue token) {
        Answer answer = send(c -> c.get()
                .uri(b -> b.path(USER_INFO_PATH).queryParam("fields", String.join(",", fields)).build())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.reveal()).accept(MediaType.APPLICATION_JSON));
        TikTokDtos.UserInfoData data = data(answer, TikTokDtos.UserInfoData.class);
        if (data.user() == null) {
            throw new PlatformContractException("TikTok returned no user profile.", null, null);
        }
        return data.user();
    }

    /** One page of the user's public videos, newest first; {@code cursor} continues after the previous page. */
    public TikTokDtos.VideoPage videos(Collection<String> fields, Long cursor, int maxCount, SecretValue token) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("max_count", Math.min(Math.max(maxCount, 1), MAX_PAGE_SIZE));
        if (cursor != null) {
            body.put("cursor", cursor);
        }
        return videoCall(VIDEO_LIST_PATH, fields, body, token);
    }

    /** Current details of up to 20 of the user's videos (also renews their cover image URLs). */
    public TikTokDtos.VideoPage queryVideos(Collection<String> fields, List<String> videoIds, SecretValue token) {
        if (videoIds.size() > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("TikTok accepts at most " + MAX_PAGE_SIZE + " video ids per query.");
        }
        return videoCall(VIDEO_QUERY_PATH, fields, Map.of("filters", Map.of("video_ids", videoIds)), token);
    }

    private TikTokDtos.VideoPage videoCall(String path, Collection<String> fields, Map<String, Object> body,
            SecretValue token) {
        String json = jsonMapper.writeValueAsString(body);
        Answer answer = send(c -> c.post()
                .uri(b -> b.path(path).queryParam("fields", String.join(",", fields)).build())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.reveal())
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).body(json));
        return data(answer, TikTokDtos.VideoPage.class);
    }

    // ---- response handling -------------------------------------------------------------------------------------

    private TikTokDtos.Token token(MultiValueMap<String, String> form) {
        Answer answer = send(c -> c.post().uri(TOKEN_PATH).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON).body(form));
        Map<String, Object> body = parse(answer);
        throwIfOAuthError(answer, body);
        if (body == null) {
            throw new PlatformContractException("TikTok returned an empty token response.", null, null);
        }
        TikTokDtos.Token token = convert(body, TikTokDtos.Token.class);
        if (token.accessToken() == null || token.accessToken().isBlank()) {
            throw new PlatformContractException("TikTok did not return an access token.", null, null);
        }
        return token;
    }

    private void throwIfOAuthError(Answer answer, Map<String, Object> body) {
        Object error = body == null ? null : body.get("error");
        String code = error instanceof String text && !text.isBlank() ? text
                : error instanceof Map<?, ?> nested && nested.get("code") instanceof String c && !"ok".equals(c) ? c
                : null;
        if (code == null && answer.status() < 400) {
            return;
        }
        log.warn("TikTok OAuth call failed: HTTP {} error {} (log_id {})", answer.status(), safe(code),
                safe(body == null ? null : body.get("log_id")));
        throw mapOAuthError(code, answer);
    }

    PlatformApiException mapOAuthError(String code, Answer answer) {
        if (code == null) {
            return byStatus(answer, null);
        }
        return switch (code) {
            case "invalid_grant" -> new TokenInvalidException("TikTok rejected the authorization grant (expired, "
                    + "revoked, already used, or a different redirect URI).", false, code, null);
            case "access_denied" -> new TokenInvalidException("TikTok denied the authorization.", true, code, null);
            case "invalid_client", "unauthorized_client" -> new PlatformContractException("TikTok rejected the client "
                    + "key or secret (check TIKTOK_CLIENT_KEY and TIKTOK_CLIENT_SECRET, and the sandbox or production "
                    + "credentials in use).", code, null);
            case "invalid_scope" -> new InsufficientPermissionException("TikTok refused a requested scope; enable it "
                    + "for the app in the TikTok developer portal.", code, null);
            case "server_error", "temporarily_unavailable" ->
                    new PlatformUnavailableException("TikTok is temporarily unavailable.", code, null);
            case "rate_limit_exceeded" -> new RateLimitedException("TikTok rate limit reached.",
                    answer.retryAfter() != null ? answer.retryAfter() : Duration.ofMinutes(1), code);
            default -> new PlatformContractException("TikTok rejected the request (" + code + ").", code, null);
        };
    }

    private <T> T data(Answer answer, Class<T> type) {
        Map<String, Object> body = parse(answer);
        String code = null;
        Object logId = null;
        if (body != null) {
            Object error = body.get("error");
            if (error instanceof Map<?, ?> nested) {
                code = nested.get("code") instanceof String c ? c : null;
                logId = nested.get("log_id");
            } else if (error instanceof String text) {
                code = text;
                logId = body.get("log_id");
            } else if (body.get("code") instanceof String flat) {
                code = flat;
                logId = body.get("log_id");
            }
        }
        boolean failed = answer.status() >= 400 || (code != null && !code.isBlank() && !"ok".equals(code));
        if (failed) {
            log.debug("TikTok API call failed: HTTP {} error {} (log_id {})", answer.status(), safe(code), safe(logId));
            throw mapApiError(code, answer);
        }
        Object data = body == null ? null : body.get("data");
        if (data == null) {
            throw new PlatformContractException("TikTok returned no data.", null, null);
        }
        return convert(data, type);
    }

    PlatformApiException mapApiError(String code, Answer answer) {
        if (code == null || code.isBlank() || "ok".equals(code)) {
            return byStatus(answer, null);
        }
        return switch (code) {
            case "access_token_invalid" -> new TokenInvalidException("TikTok rejected the stored authorization "
                    + "(expired or revoked access token).", false, code, null);
            case "scope_not_authorized", "scope_permission_missed" -> new InsufficientPermissionException(
                    "The TikTok account did not grant a permission this request needs (" + code + ").", code, null);
            case "rate_limit_exceeded" -> new RateLimitedException("TikTok rate limit reached.",
                    answer.retryAfter() != null ? answer.retryAfter() : Duration.ofMinutes(1), code);
            case "internal_error" -> new PlatformUnavailableException("TikTok is temporarily unavailable.", code, null);
            case "invalid_params" -> new PlatformContractException("TikTok rejected the request parameters.", code, null);
            default -> answer.status() >= 400 ? byStatus(answer, code)
                    : new PlatformContractException("TikTok rejected the request (" + code + ").", code, null);
        };
    }

    private static PlatformApiException byStatus(Answer answer, String code) {
        if (answer.status() < 400) {
            return new PlatformContractException("TikTok returned an unexpected response.", code, null);
        }
        return PlatformHttpErrors.fromStatus(PLATFORM, answer.status(), answer.retryAfter(), code, null);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parse(Answer answer) {
        if (answer.body() == null || answer.body().isBlank()) {
            return null;
        }
        Object parsed;
        try {
            parsed = jsonMapper.readValue(answer.body(), Object.class);
        } catch (RuntimeException e) {
            if (answer.status() >= 400) {
                throw byStatus(answer, null);
            }
            throw new PlatformContractException("TikTok returned a response that is not valid JSON.", null, null);
        }
        return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private <T> T convert(Object value, Class<T> type) {
        try {
            return jsonMapper.convertValue(value, type);
        } catch (RuntimeException e) {
            throw new PlatformContractException("TikTok returned data in an unexpected shape.", null, null);
        }
    }

    private Answer send(Function<RestClient, RestClient.RequestHeadersSpec<?>> request) {
        try {
            return request.apply(api).exchange((req, res) -> new Answer(res.getStatusCode().value(),
                    readBody(res.getBody()), retryAfter(res.getHeaders())));
        } catch (PlatformApiException e) {
            throw e;
        } catch (RestClientException e) {
            throw PlatformHttpErrors.map(PLATFORM, e);
        }
    }

    private static String readBody(java.io.InputStream body) throws IOException {
        return body == null ? null : StreamUtils.copyToString(body, StandardCharsets.UTF_8);
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds > 0 ? Duration.ofSeconds(seconds) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private MultiValueMap<String, String> clientForm() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_key", properties.clientKey());
        form.add("client_secret", properties.clientSecret());
        return form;
    }

    /** Error codes and log ids are short tokens; anything else is not logged. */
    private static String safe(Object value) {
        if (value == null) {
            return "-";
        }
        String text = value.toString();
        return text.length() <= 80 && text.matches("[A-Za-z0-9_.:-]+") ? text : "unrecognized";
    }

    /** Status, body and Retry-After of one TikTok answer. */
    record Answer(int status, String body, Duration retryAfter) {
    }
}
