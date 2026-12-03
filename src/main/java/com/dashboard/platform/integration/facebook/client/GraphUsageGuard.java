package com.dashboard.platform.integration.facebook.client;

import com.dashboard.platform.integration.spi.RateLimitedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Slows down before Meta blocks the app. Every Graph response reports usage as percentages of Meta's limits
 * ({@code X-App-Usage} for the app, {@code X-Page-Usage} and {@code X-Business-Use-Case-Usage} per Page, the latter
 * with {@code estimated_time_to_regain_access} in minutes). At {@value #PAUSE_AT_PERCENT}% or more, collection requests
 * for that Page (or for every Page, when the app is affected) pause until Meta's estimate, or for
 * {@link #DEFAULT_PAUSE} when it gives none; the sync engine re-queues the job for that moment.
 * <p>
 * Sign-in, token and Page-list requests are never paused here (they are rare and the person is waiting for them);
 * Meta's own throttling errors still apply to them.
 */
@Slf4j
@Component
public class GraphUsageGuard {

    static final int PAUSE_AT_PERCENT = 90;
    static final Duration DEFAULT_PAUSE = Duration.ofMinutes(10);
    private static final String APP = "app";

    private final Map<String, Instant> pausedUntil = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public GraphUsageGuard(JsonMapper jsonMapper, Clock clock) {
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** Throws {@link RateLimitedException} while collection for the app or this Page is paused. */
    public void check(String pageId) {
        Instant now = clock.instant();
        Instant app = pausedUntil.get(APP);
        Instant page = pageId == null ? null : pausedUntil.get(pageId);
        Instant until = app == null ? page : page == null ? app : (app.isAfter(page) ? app : page);
        if (until != null && until.isAfter(now)) {
            throw new RateLimitedException("Facebook usage reached " + PAUSE_AT_PERCENT + "% of Meta's rate limit; "
                    + "requests for this Page resume at " + until.truncatedTo(ChronoUnit.MINUTES) + " (UTC).",
                    Duration.between(now, until), "usage");
        }
    }

    /** Reads the usage headers of a Graph response made for {@code pageId} (null when not Page-specific). */
    public void record(HttpHeaders headers, String pageId) {
        if (headers == null) {
            return;
        }
        if (percent(parse(headers.getFirst("X-App-Usage"))) >= PAUSE_AT_PERCENT) {
            pause(APP, DEFAULT_PAUSE, "the app");
        }
        if (pageId != null && percent(parse(headers.getFirst("X-Page-Usage"))) >= PAUSE_AT_PERCENT) {
            pause(pageId, DEFAULT_PAUSE, "Page " + pageId);
        }
        JsonNode businessUseCases = parse(headers.getFirst("X-Business-Use-Case-Usage"));
        if (businessUseCases != null && businessUseCases.isObject()) {
            for (Map.Entry<String, JsonNode> useCase : businessUseCases.properties()) {
                int highest = 0;
                long regainMinutes = 0;
                for (JsonNode entry : useCase.getValue()) {
                    highest = Math.max(highest, percent(entry));
                    regainMinutes = Math.max(regainMinutes, entry.path("estimated_time_to_regain_access").asLong(0));
                }
                if (highest >= PAUSE_AT_PERCENT || regainMinutes > 0) {
                    pause(useCase.getKey(), regainMinutes > 0 ? Duration.ofMinutes(regainMinutes) : DEFAULT_PAUSE,
                            "Page " + useCase.getKey());
                }
            }
        }
    }

    /** Forgets every pause (tests). */
    public void reset() {
        pausedUntil.clear();
    }

    private void pause(String key, Duration duration, String what) {
        Instant until = clock.instant().plus(duration);
        Instant merged = pausedUntil.merge(key, until, (a, b) -> a.isAfter(b) ? a : b);
        log.info("Facebook usage for {} reached {}% of Meta's limit; collection pauses until {}", what,
                PAUSE_AT_PERCENT, merged);
    }

    private JsonNode parse(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return jsonMapper.readTree(header);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Highest of Meta's usage percentages ({@code call_count}, {@code total_cputime}, {@code total_time}). */
    private static int percent(JsonNode usage) {
        if (usage == null || !usage.isObject()) {
            return 0;
        }
        return Math.max(usage.path("call_count").asInt(0),
                Math.max(usage.path("total_cputime").asInt(0), usage.path("total_time").asInt(0)));
    }
}
