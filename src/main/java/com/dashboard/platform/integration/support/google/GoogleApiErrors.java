package com.dashboard.platform.integration.support.google;

import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.QuotaExhaustedException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import com.dashboard.platform.integration.support.PlatformHttpErrors;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Maps Google API errors to platform exceptions. YouTube daily quota resets at midnight Pacific Time
 * (https://developers.google.com/youtube/v3/determine_quota_cost), so quota exhaustion re-queues until then.
 */
public final class GoogleApiErrors {

    private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private static final Set<String> QUOTA_REASONS = Set.of("quotaExceeded", "dailyLimitExceeded");
    private static final Set<String> RATE_REASONS = Set.of("rateLimitExceeded", "userRateLimitExceeded");
    private static final Set<String> PERMISSION_REASONS = Set.of("forbidden", "insufficientPermissions",
            "insufficientPermission", "PERMISSION_DENIED");
    /** The API is not enabled in the Google Cloud project that owns the OAuth client / API key. */
    private static final Set<String> API_DISABLED_REASONS = Set.of("accessNotConfigured", "SERVICE_DISABLED");
    private static final Pattern GOOGLE_SERVICE = Pattern.compile("([a-z0-9-]+[.]googleapis[.]com)");

    private GoogleApiErrors() {
    }

    public static PlatformApiException map(String platformName, RestClientException ex,
            tools.jackson.databind.json.JsonMapper jsonMapper, Clock clock) {
        if (!(ex instanceof RestClientResponseException response)) {
            return PlatformHttpErrors.map(platformName, ex);
        }
        int status = response.getStatusCode().value();
        GoogleApiError error = parse(response, jsonMapper);
        String reason = error == null ? null : error.firstReason();
        if (status == 403 && isApiDisabled(error, reason)) {
            String service = serviceName(error);
            return new PlatformNotConfiguredException("The Google API " + (service == null ? "" : service + " ")
                    + "is not enabled in the Google Cloud project of your OAuth client. Enable it in Google Cloud "
                    + "Console (APIs & Services → Library), wait a few minutes, then try again.",
                    reason == null ? "accessNotConfigured" : reason);
        }
        if (reason != null && (QUOTA_REASONS.contains(reason) || "RESOURCE_EXHAUSTED".equals(reason))) {
            if ("RESOURCE_EXHAUSTED".equals(reason)) {
                return new QuotaExhaustedException(platformName + " quota exhausted.",
                        clock.instant().plus(Duration.ofHours(1)), reason);
            }
            ZonedDateTime midnight = ZonedDateTime.now(clock.withZone(PACIFIC)).toLocalDate().plusDays(1)
                    .atStartOfDay(PACIFIC).plusMinutes(5);
            return new QuotaExhaustedException(platformName + " daily quota exhausted.", midnight.toInstant(), reason);
        }
        if (reason != null && RATE_REASONS.contains(reason)) {
            return new RateLimitedException(platformName + " rate limit reached.", Duration.ofMinutes(1), reason);
        }
        if (status == 401) {
            return new TokenInvalidException(platformName + " rejected the stored authorization.", false, reason, ex);
        }
        if (status == 403 && (reason == null || PERMISSION_REASONS.contains(reason))) {
            return new InsufficientPermissionException(platformName + " denied access (missing permission).", reason, ex);
        }
        return PlatformHttpErrors.fromStatus(platformName, status, PlatformHttpErrors.retryAfter(response), reason, ex);
    }

    private static GoogleApiError parse(RestClientResponseException response,
            tools.jackson.databind.json.JsonMapper jsonMapper) {
        try {
            String body = response.getResponseBodyAsString();
            if (body == null || body.isBlank()) {
                return null;
            }
            return jsonMapper.readValue(body, GoogleApiError.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isApiDisabled(GoogleApiError error, String reason) {
        if (reason != null && API_DISABLED_REASONS.contains(reason)) {
            return true;
        }
        String message = error == null || error.error() == null ? null : error.error().message();
        return message != null && (message.contains("has not been used in project") || message.contains("it is disabled"));
    }

    /** The service to enable, e.g. youtubeanalytics.googleapis.com (taken from Google's message). */
    private static String serviceName(GoogleApiError error) {
        String message = error == null || error.error() == null ? null : error.error().message();
        if (message == null) {
            return null;
        }
        Matcher matcher = GOOGLE_SERVICE.matcher(message);
        return matcher.find() ? matcher.group(1) : null;
    }
}
