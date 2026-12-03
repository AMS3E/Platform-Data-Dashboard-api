package com.dashboard.platform.analytics.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link MetricSampleRepository}. */
@Repository
@RequiredArgsConstructor
public class MetricSampleRepositoryImpl implements MetricSampleRepository {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public List<Sample> findBetween(UUID accountId, Instant from, Instant to) {
        return jdbcTemplate.query("""
                SELECT metric_definition_id, sampled_at, value FROM account_metric_samples
                WHERE platform_account_id = ? AND sampled_at >= ? AND sampled_at <= ?
                ORDER BY sampled_at
                """, (rs, i) -> new Sample(rs.getInt(1), rs.getTimestamp(2).toInstant(), rs.getBigDecimal(3)),
                accountId, Timestamp.from(from), Timestamp.from(to));
    }
}
