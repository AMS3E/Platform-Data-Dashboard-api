package com.dashboard.platform.ga4report.support;

import com.dashboard.platform.common.exception.ApiException;
import com.dashboard.platform.common.exception.ServiceUnavailableException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Keeps live GA4 reports inside Google's per-property limits (checked 2026-12-02): at most {@link #CONCURRENT}
 * requests at once (Google allows 10, the sync uses the rest), and at most {@link #THRESHOLDED_PER_HOUR} potentially
 * thresholded requests (demographics, interests, audiences) per hour (Google allows 120). Per backend instance.
 */
@Component
public class Ga4QuotaGuard {

    static final int CONCURRENT = 5;
    static final int THRESHOLDED_PER_HOUR = 100;
    static final Duration WAIT = Duration.ofSeconds(20);
    private static final Duration HOUR = Duration.ofHours(1);

    private final Map<String, Semaphore> slots = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> thresholded = new ConcurrentHashMap<>();
    private final Clock clock;

    public Ga4QuotaGuard(Clock clock) {
        this.clock = clock;
    }

    /**
     * Runs one Google Analytics request for the property: counts its potentially thresholded reports first (refusing
     * when the hour's budget is spent), then waits for a free slot.
     */
    public <T> T call(String propertyId, int thresholdedReports, Supplier<T> request) {
        if (thresholdedReports > 0) {
            reserveThresholded(propertyId, thresholdedReports);
        }
        Semaphore slot = slots.computeIfAbsent(propertyId, k -> new Semaphore(CONCURRENT, true));
        boolean acquired;
        try {
            acquired = slot.tryAcquire(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceUnavailableException("ga4-busy", "Google Analytics reports are busy. Try again shortly.",
                    Duration.ofSeconds(5));
        }
        if (!acquired) {
            throw new ServiceUnavailableException("ga4-busy",
                    "Too many Google Analytics reports are running for this property. Try again shortly.",
                    Duration.ofSeconds(10));
        }
        try {
            return request.get();
        } finally {
            slot.release();
        }
    }

    private void reserveThresholded(String propertyId, int count) {
        Deque<Instant> window = thresholded.computeIfAbsent(propertyId, k -> new ArrayDeque<>());
        Instant now = clock.instant();
        synchronized (window) {
            while (!window.isEmpty() && !window.peekFirst().plus(HOUR).isAfter(now)) {
                window.pollFirst();
            }
            if (window.size() + count > THRESHOLDED_PER_HOUR) {
                Duration wait = window.isEmpty() ? HOUR : Duration.between(now, window.peekFirst().plus(HOUR));
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ga4-threshold-quota",
                        "Google Analytics allows a limited number of demographic and audience reports per hour for "
                                + "this property. Try again in " + Math.max(1, wait.toMinutes()) + " minutes.",
                        wait, null);
            }
            for (int i = 0; i < count; i++) {
                window.addLast(now);
            }
        }
    }
}
