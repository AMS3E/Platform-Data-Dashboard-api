package com.dashboard.platform.synchronization.support;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/** Exponential backoff with "equal jitter": half the delay is fixed, half is random, capped at {@code max}. */
public final class BackoffPolicy {

    private BackoffPolicy() {
    }

    public static Duration delay(int attempt, Duration base, Duration max) {
        long exponent = Math.min(Math.max(attempt - 1, 0), 20);
        long millis = Math.min(max.toMillis(), base.toMillis() * (1L << exponent));
        long half = millis / 2;
        return Duration.ofMillis(half + ThreadLocalRandom.current().nextLong(half + 1));
    }
}
