package com.dashboard.platform.integration.support;

import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Generic HTTP-status → platform exception mapping. Integrations refine it with platform-specific error bodies
 * (e.g. YouTube {@code quotaExceeded}, Meta code 190) before falling back to this.
 */
public final class PlatformHttpErrors {

    private PlatformHttpErrors() {
    }

    public static PlatformApiException map(String platformName, RestClientException ex) {
        if (ex instanceof RestClientResponseException response) {
            return fromStatus(platformName, response.getStatusCode().value(), retryAfter(response), null, ex);
        }
        if (ex instanceof ResourceAccessException) {
            if (isResponseTimeout(ex)) {
                return new PlatformUnavailableException(platformName + " did not answer in time.", "TIMEOUT", ex);
            }
            return new PlatformUnavailableException(platformName + " could not be reached.", null, ex);
        }
        return new PlatformUnavailableException(platformName + " request failed.", null, ex);
    }

    public static PlatformApiException fromStatus(String platformName, int status, Duration retryAfter,
            String platformErrorCode, Throwable cause) {
        if (status == 401) {
            return new TokenInvalidException(platformName + " rejected the stored authorization.", false,
                    platformErrorCode, cause);
        }
        if (status == 403) {
            return new InsufficientPermissionException(platformName + " denied access to this resource.",
                    platformErrorCode, cause);
        }
        if (status == 429) {
            return new RateLimitedException(platformName + " rate limit reached.", retryAfter, platformErrorCode);
        }
        if (status >= 500) {
            return new PlatformUnavailableException(platformName + " is temporarily unavailable.", platformErrorCode, cause);
        }
        return new PlatformContractException(platformName + " rejected the request (HTTP " + status + ").",
                platformErrorCode, cause);
    }

    /** The connection was made but no answer came within the read timeout (a connect timeout is "not reached"). */
    private static boolean isResponseTimeout(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    public static Duration retryAfter(RestClientResponseException response) {
        HttpHeaders headers = response.getResponseHeaders();
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
