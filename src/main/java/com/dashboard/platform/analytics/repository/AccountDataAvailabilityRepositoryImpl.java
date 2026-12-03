package com.dashboard.platform.analytics.repository;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AccountDataAvailabilityRepositoryImpl implements AccountDataAvailabilityRepository {

    /** Parameters: account, category, from, to, job, checked at, success at (null on error), error. */
    private static final String RECORD_CHECK = """
            INSERT INTO account_data_availability AS a (platform_account_id, category, last_requested_from,
                last_requested_to, last_sync_job_id, last_checked_at, last_success_at, last_error, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (platform_account_id, category) DO UPDATE SET
                last_requested_from = CASE WHEN a.last_sync_job_id IS NOT DISTINCT FROM EXCLUDED.last_sync_job_id
                    THEN LEAST(a.last_requested_from, EXCLUDED.last_requested_from) ELSE EXCLUDED.last_requested_from END,
                last_requested_to = CASE WHEN a.last_sync_job_id IS NOT DISTINCT FROM EXCLUDED.last_sync_job_id
                    THEN GREATEST(a.last_requested_to, EXCLUDED.last_requested_to) ELSE EXCLUDED.last_requested_to END,
                last_error = CASE WHEN a.last_sync_job_id IS NOT DISTINCT FROM EXCLUDED.last_sync_job_id
                    THEN COALESCE(EXCLUDED.last_error, a.last_error) ELSE EXCLUDED.last_error END,
                last_success_at = CASE
                    WHEN (CASE WHEN a.last_sync_job_id IS NOT DISTINCT FROM EXCLUDED.last_sync_job_id
                            THEN COALESCE(EXCLUDED.last_error, a.last_error) ELSE EXCLUDED.last_error END) IS NULL
                        THEN EXCLUDED.last_checked_at
                    ELSE a.last_success_at END,
                last_sync_job_id = EXCLUDED.last_sync_job_id,
                last_checked_at = EXCLUDED.last_checked_at,
                updated_at = now()
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public Map<String, Row> findAll(UUID accountId) {
        Map<String, Row> rows = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT category, last_requested_from, last_requested_to, last_sync_job_id, last_checked_at,
                    last_success_at, last_error, earliest_available_date, latest_available_date, typical_lag_minutes,
                    lag_samples
                FROM account_data_availability WHERE platform_account_id = ?
                """, rs -> {
            rows.put(rs.getString("category"), new Row(rs.getString("category"),
                    rs.getObject("last_requested_from", LocalDate.class), rs.getObject("last_requested_to", LocalDate.class),
                    rs.getObject("last_sync_job_id", UUID.class), instant(rs, "last_checked_at"),
                    instant(rs, "last_success_at"), rs.getString("last_error"),
                    rs.getObject("earliest_available_date", LocalDate.class),
                    rs.getObject("latest_available_date", LocalDate.class),
                    (Integer) rs.getObject("typical_lag_minutes"), rs.getInt("lag_samples")));
        }, accountId);
        return rows;
    }

    @Override
    public void recordCheck(UUID accountId, String category, LocalDate from, LocalDate to, UUID syncJobId, Instant at,
            String error) {
        jdbcTemplate.update(RECORD_CHECK, accountId, category, date(from), date(to), syncJobId, Timestamp.from(at),
                error == null ? Timestamp.from(at) : null, truncate(error));
    }

    @Override
    public void updateDerived(UUID accountId, String category, LocalDate earliest, LocalDate latest, Integer lagMinutes,
            int lagSamples) {
        jdbcTemplate.update("""
                UPDATE account_data_availability SET earliest_available_date = ?, latest_available_date = ?,
                    typical_lag_minutes = ?, lag_samples = ?, updated_at = now()
                WHERE platform_account_id = ? AND category = ?
                """, date(earliest), date(latest), lagMinutes, lagSamples, accountId, category);
    }

    @Override
    public LocalDate[] storedDays(UUID accountId, Collection<String> metricCodes, boolean content) {
        String sql = (content ? """
                SELECT min(cm.period_start), max(cm.period_end) FROM content_metrics cm
                JOIN content_items ci ON ci.id = cm.content_item_id
                JOIN metric_definitions d ON d.id = cm.metric_definition_id
                WHERE ci.platform_account_id = ? AND cm.period_type = 'DAY'
                """ : """
                SELECT min(m.period_start), max(m.period_end) FROM account_metrics m
                JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE m.platform_account_id = ? AND m.period_type = 'DAY'
                """) + codeFilter(metricCodes);
        LocalDate[] span = new LocalDate[2];
        jdbcTemplate.query(connection -> statement(connection.prepareStatement(sql), accountId, metricCodes, null,
                connection), rs -> {
            span[0] = rs.getObject(1, LocalDate.class);
            span[1] = rs.getObject(2, LocalDate.class);
        });
        return span;
    }

    @Override
    public List<FirstArrival> firstArrivals(UUID accountId, Collection<String> metricCodes, boolean content,
            LocalDate since) {
        String sql = (content ? """
                SELECT cm.period_start AS day, min(cm.first_collected_at) AS first_at FROM content_metrics cm
                JOIN content_items ci ON ci.id = cm.content_item_id
                JOIN metric_definitions d ON d.id = cm.metric_definition_id
                WHERE ci.platform_account_id = ? AND cm.period_type = 'DAY' AND cm.period_start >= ?
                """ : """
                SELECT m.period_start AS day, min(m.first_collected_at) AS first_at FROM account_metrics m
                JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE m.platform_account_id = ? AND m.period_type = 'DAY' AND m.period_start >= ?
                """) + codeFilter(metricCodes) + " GROUP BY day ORDER BY day";
        List<FirstArrival> result = new ArrayList<>();
        jdbcTemplate.query(connection -> statement(connection.prepareStatement(sql), accountId, metricCodes, since,
                connection), rs -> {
            result.add(new FirstArrival(rs.getObject("day", LocalDate.class), instant(rs, "first_at")));
        });
        return result;
    }

    /** Every daily account metric when no codes are given; otherwise the given codes. */
    private static String codeFilter(Collection<String> metricCodes) {
        return metricCodes == null || metricCodes.isEmpty() ? " AND d.scope = 'ACCOUNT'" : " AND d.code = ANY (?)";
    }

    private static PreparedStatement statement(PreparedStatement ps, UUID accountId, Collection<String> metricCodes,
            LocalDate since, java.sql.Connection connection) throws SQLException {
        int index = 1;
        ps.setObject(index++, accountId);
        if (since != null) {
            ps.setDate(index++, Date.valueOf(since));
        }
        if (metricCodes != null && !metricCodes.isEmpty()) {
            ps.setArray(index, connection.createArrayOf("varchar", metricCodes.toArray(String[]::new)));
        }
        return ps;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Date date(LocalDate value) {
        return value == null ? null : Date.valueOf(value);
    }

    private static String truncate(String value) {
        return value == null ? null : value.length() > 500 ? value.substring(0, 500) : value;
    }
}
