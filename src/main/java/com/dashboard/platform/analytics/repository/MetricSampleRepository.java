package com.dashboard.platform.analytics.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read access to the hourly live-counter samples. */
public interface MetricSampleRepository {

    /** One recorded value of one metric. */
    record Sample(int metricDefinitionId, Instant sampledAt, BigDecimal value) {
    }

    /** Samples of the account between {@code from} and {@code to}, oldest first. */
    List<Sample> findBetween(UUID accountId, Instant from, Instant to);
}
