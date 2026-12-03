package com.dashboard.platform.ga4report.support;

import com.dashboard.platform.common.exception.ApiException;
import com.dashboard.platform.integration.spi.InsufficientPermissionException;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.PlatformNotConfiguredException;
import com.dashboard.platform.integration.spi.QuotaExhaustedException;
import com.dashboard.platform.integration.spi.RateLimitedException;
import com.dashboard.platform.integration.spi.TokenInvalidException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.http.HttpStatus;

/** Turns Google Analytics failures of a live report into problem responses a person can act on. */
public final class Ga4Errors {

    private Ga4Errors() {
    }

    public static ApiException toProblem(PlatformApiException e, Clock clock) {
        if (e instanceof TokenInvalidException) {
            return new ApiException(HttpStatus.CONFLICT, "account-needs-reauth",
                    "Google Analytics no longer accepts this sign-in. Reconnect Google Analytics on Connected Platforms.");
        }
        if (e instanceof InsufficientPermissionException) {
            return new ApiException(HttpStatus.FORBIDDEN, "ga4-permission",
                    "The connected Google account cannot read this property's reports (missing permission).");
        }
        if (e instanceof RateLimitedException rate) {
            return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ga4-quota",
                    "Google Analytics asked to slow down. Try again in a minute.", rate.getRetryAfter(), null);
        }
        if (e instanceof QuotaExhaustedException quota) {
            Duration wait = quota.getResetAt() == null ? Duration.ofHours(1)
                    : Duration.between(clock.instant(), quota.getResetAt());
            return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ga4-quota",
                    "This property's Google Analytics report quota is used up for now. Try again later.",
                    wait.isNegative() ? Duration.ofMinutes(1) : wait, null);
        }
        if (e instanceof PlatformNotConfiguredException) {
            return new ApiException(HttpStatus.CONFLICT, "ga4-not-configured", e.getMessage());
        }
        if (e instanceof PlatformContractException) {
            // A rejected report: Google's reason names the incompatible field (safe to show).
            return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ga4-report-invalid", e.getMessage());
        }
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ga4-unavailable",
                "Google Analytics is not answering right now. Try again shortly.", Duration.ofSeconds(30), null);
    }
}
