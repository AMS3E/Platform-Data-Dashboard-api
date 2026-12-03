package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.integration.spi.ContentAttributes;
import com.dashboard.platform.integration.spi.ContentObservation;
import java.sql.Array;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link MetricWriteRepository} (batched PostgreSQL upserts). */
@Repository
@RequiredArgsConstructor
public class MetricWriteRepositoryImpl implements MetricWriteRepository {

    private static final String UPSERT_ACCOUNT = """
            INSERT INTO account_metrics (platform_account_id, metric_definition_id, period_type, period_start, period_end,
                dimension_key, dimension_value, value, access_basis, quality_flags, first_collected_at, collected_at, sync_job_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (platform_account_id, metric_definition_id, period_type, period_start, period_end,
                dimension_key, dimension_value)
            DO UPDATE SET value = EXCLUDED.value, access_basis = EXCLUDED.access_basis,
                quality_flags = EXCLUDED.quality_flags, collected_at = EXCLUDED.collected_at,
                sync_job_id = EXCLUDED.sync_job_id
            """;

    private static final String UPSERT_CONTENT = """
            INSERT INTO content_metrics (content_item_id, metric_definition_id, period_type, period_start, period_end,
                value, access_basis, quality_flags, first_collected_at, collected_at, sync_job_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (content_item_id, metric_definition_id, period_type, period_start, period_end)
            DO UPDATE SET value = EXCLUDED.value, access_basis = EXCLUDED.access_basis,
                quality_flags = EXCLUDED.quality_flags, collected_at = EXCLUDED.collected_at,
                sync_job_id = EXCLUDED.sync_job_id
            """;

    private static final String UPSERT_SAMPLE = """
            INSERT INTO account_metric_samples (platform_account_id, metric_definition_id, hour_start, sampled_at, value,
                access_basis)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (platform_account_id, metric_definition_id, hour_start)
            DO UPDATE SET sampled_at = EXCLUDED.sampled_at, value = EXCLUDED.value, access_basis = EXCLUDED.access_basis
            """;

    /**
     * Parameter 3 is the type or null (new items become VIDEO), parameter 17 the same value again so the update can
     * tell "no type given" from VIDEO. A confirmed type (from the platform's own lists) is only replaced by another
     * confirmed one; details given as null keep the stored values.
     */
    private static final String UPSERT_CONTENT_ITEM = """
            INSERT INTO content_items (id, platform_account_id, external_content_id, content_type, title, permalink,
                thumbnail_url, published_at, access_basis, metadata_refreshed_at, description, duration_seconds,
                privacy_status, live_scheduled_at, live_started_at, live_ended_at, content_type_confirmed,
                created_at, updated_at)
            VALUES (uuidv7(), ?, ?, COALESCE(?, 'VIDEO'), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
            ON CONFLICT (platform_account_id, external_content_id)
            DO UPDATE SET content_type = CASE
                    WHEN CAST(? AS VARCHAR) IS NULL THEN content_items.content_type
                    WHEN EXCLUDED.content_type_confirmed OR NOT content_items.content_type_confirmed
                        THEN EXCLUDED.content_type
                    ELSE content_items.content_type END,
                content_type_confirmed = content_items.content_type_confirmed OR EXCLUDED.content_type_confirmed,
                title = EXCLUDED.title, permalink = EXCLUDED.permalink,
                thumbnail_url = EXCLUDED.thumbnail_url, published_at = EXCLUDED.published_at,
                access_basis = EXCLUDED.access_basis, metadata_refreshed_at = EXCLUDED.metadata_refreshed_at,
                description = COALESCE(EXCLUDED.description, content_items.description),
                duration_seconds = COALESCE(EXCLUDED.duration_seconds, content_items.duration_seconds),
                privacy_status = COALESCE(EXCLUDED.privacy_status, content_items.privacy_status),
                live_scheduled_at = COALESCE(EXCLUDED.live_scheduled_at, content_items.live_scheduled_at),
                live_started_at = COALESCE(EXCLUDED.live_started_at, content_items.live_started_at),
                live_ended_at = COALESCE(EXCLUDED.live_ended_at, content_items.live_ended_at),
                removed_at = NULL, updated_at = now()
            RETURNING id
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public int upsertAccountMetrics(List<MetricRow> rows, UUID syncJobId, Instant collectedAt) {
        if (rows.isEmpty()) {
            return 0;
        }
        Timestamp now = Timestamp.from(collectedAt);
        jdbcTemplate.batchUpdate(UPSERT_ACCOUNT, rows, 500, (ps, row) -> {
            ps.setObject(1, row.subjectId());
            ps.setInt(2, row.metricDefinitionId());
            ps.setString(3, row.periodType().name());
            ps.setDate(4, Date.valueOf(row.periodStart()));
            ps.setDate(5, Date.valueOf(row.periodEnd()));
            ps.setString(6, row.dimensionKey() == null ? "" : row.dimensionKey());
            ps.setString(7, row.dimensionValue() == null ? "" : truncate(row.dimensionValue(), 255));
            ps.setBigDecimal(8, row.value());
            ps.setString(9, row.accessBasis().name());
            ps.setArray(10, textArray(ps, row));
            ps.setTimestamp(11, now);
            ps.setTimestamp(12, now);
            ps.setObject(13, syncJobId);
        });
        return rows.size();
    }

    @Override
    public int upsertContentMetrics(List<MetricRow> rows, UUID syncJobId, Instant collectedAt) {
        if (rows.isEmpty()) {
            return 0;
        }
        Timestamp now = Timestamp.from(collectedAt);
        jdbcTemplate.batchUpdate(UPSERT_CONTENT, rows, 500, (ps, row) -> {
            ps.setObject(1, row.subjectId());
            ps.setInt(2, row.metricDefinitionId());
            ps.setString(3, row.periodType().name());
            ps.setDate(4, Date.valueOf(row.periodStart()));
            ps.setDate(5, Date.valueOf(row.periodEnd()));
            ps.setBigDecimal(6, row.value());
            ps.setString(7, row.accessBasis().name());
            ps.setArray(8, textArray(ps, row));
            ps.setTimestamp(9, now);
            ps.setTimestamp(10, now);
            ps.setObject(11, syncJobId);
        });
        return rows.size();
    }

    @Override
    public int upsertSamples(List<MetricRow> rows, Instant sampledAt) {
        if (rows.isEmpty()) {
            return 0;
        }
        Timestamp at = Timestamp.from(sampledAt);
        Timestamp hour = Timestamp.from(sampledAt.truncatedTo(java.time.temporal.ChronoUnit.HOURS));
        jdbcTemplate.batchUpdate(UPSERT_SAMPLE, rows, 500, (ps, row) -> {
            ps.setObject(1, row.subjectId());
            ps.setInt(2, row.metricDefinitionId());
            ps.setTimestamp(3, hour);
            ps.setTimestamp(4, at);
            ps.setBigDecimal(5, row.value());
            ps.setString(6, row.accessBasis().name());
        });
        return rows.size();
    }

    @Override
    public int deleteSamplesBefore(Instant cutoff) {
        return jdbcTemplate.update("DELETE FROM account_metric_samples WHERE sampled_at < ?", Timestamp.from(cutoff));
    }

    @Override
    public UUID upsertContentItem(UUID accountId, ContentObservation item, AccessMode accessBasis, Instant refreshedAt) {
        ContentAttributes details = item.attributes();
        String type = item.contentType() == null ? null : item.contentType().name();
        boolean confirmed = type != null && details != null && details.typeConfirmed();
        return jdbcTemplate.queryForObject(UPSERT_CONTENT_ITEM, UUID.class, accountId,
                truncate(item.externalContentId(), 255), type, truncate(item.title(), 1000),
                truncate(item.permalink(), 2048), truncate(item.thumbnailUrl(), 2048), timestamp(item.publishedAt()),
                accessBasis.name(), Timestamp.from(refreshedAt),
                details == null ? null : details.description(),
                details == null ? null : details.durationSeconds(),
                details == null ? null : truncate(details.privacyStatus(), 16),
                details == null ? null : timestamp(details.liveScheduledAt()),
                details == null ? null : timestamp(details.liveStartedAt()),
                details == null ? null : timestamp(details.liveEndedAt()),
                confirmed, type);
    }

    @Override
    public int updateInferredContentTypes(UUID accountId, Map<String, ContentType> types) {
        if (types == null || types.isEmpty()) {
            return 0;
        }
        List<Map.Entry<String, ContentType>> entries = List.copyOf(types.entrySet());
        int[][] counts = jdbcTemplate.batchUpdate("""
                UPDATE content_items SET content_type = ?, updated_at = now()
                WHERE platform_account_id = ? AND external_content_id = ? AND NOT content_type_confirmed
                  AND content_type <> ?
                """, entries, 500, (ps, entry) -> {
            ps.setString(1, entry.getValue().name());
            ps.setObject(2, accountId);
            ps.setString(3, entry.getKey());
            ps.setString(4, entry.getValue().name());
        });
        return java.util.Arrays.stream(counts).flatMapToInt(java.util.Arrays::stream).map(c -> Math.max(c, 0)).sum();
    }

    @Override
    public int markContentRemoved(UUID accountId, Collection<String> externalContentIds, Instant at) {
        if (externalContentIds == null || externalContentIds.isEmpty()) {
            return 0;
        }
        String[] ids = externalContentIds.stream().filter(java.util.Objects::nonNull).distinct().toArray(String[]::new);
        Integer changed = jdbcTemplate.execute((java.sql.Connection connection) -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    UPDATE content_items SET removed_at = ?, updated_at = now()
                    WHERE platform_account_id = ? AND removed_at IS NULL AND external_content_id = ANY (?)
                    """)) {
                ps.setTimestamp(1, Timestamp.from(at));
                ps.setObject(2, accountId);
                ps.setArray(3, connection.createArrayOf("varchar", ids));
                return ps.executeUpdate();
            }
        });
        return changed == null ? 0 : changed;
    }

    @Override
    public java.util.Set<String> dailyMetricsActiveSince(UUID accountId, LocalDate since) {
        return new java.util.HashSet<>(jdbcTemplate.queryForList("""
                SELECT DISTINCT d.code FROM account_metrics m JOIN metric_definitions d ON d.id = m.metric_definition_id
                WHERE m.platform_account_id = ? AND m.period_type = 'DAY' AND m.period_start >= ? AND m.value <> 0
                """, String.class, accountId, Date.valueOf(since)));
    }

    @Override
    public List<String> activeContentIds(UUID accountId) {
        return jdbcTemplate.queryForList("""
                SELECT external_content_id FROM content_items
                WHERE platform_account_id = ? AND removed_at IS NULL ORDER BY external_content_id
                """, String.class, accountId);
    }

    @Override
    public int deleteContentRemovedBefore(Instant cutoff) {
        return jdbcTemplate.update("DELETE FROM content_items WHERE removed_at IS NOT NULL AND removed_at < ?",
                Timestamp.from(cutoff));
    }

    @Override
    public int deleteContentHistoryBefore(short platformId, java.time.LocalDate before) {
        // The newer row that makes an old one deletable is found through ux_content_metrics_natural.
        return jdbcTemplate.update("""
                DELETE FROM content_metrics cm
                USING content_items ci, platform_accounts pa
                WHERE cm.content_item_id = ci.id AND ci.platform_account_id = pa.id AND pa.platform_id = ?
                  AND cm.period_start < ?
                  AND EXISTS (SELECT 1 FROM content_metrics newer
                              WHERE newer.content_item_id = cm.content_item_id
                                AND newer.metric_definition_id = cm.metric_definition_id
                                AND newer.period_start > cm.period_start)
                """, platformId, java.sql.Date.valueOf(before));
    }

    private static Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    @Override
    public Map<String, UUID> findContentItemIds(UUID accountId, Collection<String> externalContentIds) {
        Map<String, UUID> ids = new HashMap<>();
        if (externalContentIds == null || externalContentIds.isEmpty()) {
            return ids;
        }
        List<String> distinct = externalContentIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        for (int start = 0; start < distinct.size(); start += 1000) {
            List<String> chunk = distinct.subList(start, Math.min(start + 1000, distinct.size()));
            jdbcTemplate.query(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                        SELECT external_content_id, id FROM content_items
                        WHERE platform_account_id = ? AND removed_at IS NULL AND external_content_id = ANY (?)
                        """);
                ps.setObject(1, accountId);
                ps.setArray(2, connection.createArrayOf("varchar", chunk.toArray(String[]::new)));
                return ps;
            }, rs -> {
                ids.put(rs.getString(1), rs.getObject(2, UUID.class));
            });
        }
        return ids;
    }

    @Override
    public Optional<LocalDate> earliestAccountDataDate(UUID accountId) {
        LocalDate date = jdbcTemplate.queryForObject(
                "SELECT min(period_start) FROM account_metrics WHERE platform_account_id = ?", LocalDate.class, accountId);
        return Optional.ofNullable(date);
    }

    @Override
    public Optional<LocalDate> latestDailyDataDate(UUID accountId) {
        LocalDate date = jdbcTemplate.queryForObject(
                "SELECT max(period_end) FROM account_metrics WHERE platform_account_id = ? AND period_type = 'DAY'",
                LocalDate.class, accountId);
        return Optional.ofNullable(date);
    }

    /**
     * Daily values first, then recorded counts, then any other period. Every lookup reads one entry of the natural-key
     * index (account, metric, period type, period start), so this stays cheap however much history is stored; COALESCE
     * evaluates the later lookups only when the earlier ones found nothing.
     */
    @Override
    public Map<String, StoredDateSpan> storedDateSpans(UUID accountId) {
        Map<String, StoredDateSpan> result = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT d.code,
                  COALESCE(
                    (SELECT m.period_start FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id AND m.period_type = 'DAY' ORDER BY m.period_start LIMIT 1),
                    (SELECT m.period_start FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id AND m.period_type = 'INSTANT' ORDER BY m.period_start LIMIT 1),
                    (SELECT min(m.period_start) FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id)) AS first_day,
                  COALESCE(
                    (SELECT m.period_end FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id AND m.period_type = 'DAY' ORDER BY m.period_start DESC LIMIT 1),
                    (SELECT m.period_end FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id AND m.period_type = 'INSTANT' ORDER BY m.period_start DESC LIMIT 1),
                    (SELECT max(m.period_end) FROM account_metrics m WHERE m.platform_account_id = a.id
                       AND m.metric_definition_id = d.id)) AS latest_day
                FROM platform_accounts a
                JOIN metric_definitions d ON d.platform_id = a.platform_id AND d.scope = 'ACCOUNT'
                WHERE a.id = ?
                ORDER BY d.display_order, d.code
                """, rs -> {
            result.put(rs.getString("code"), new StoredDateSpan(rs.getObject("first_day", LocalDate.class),
                    rs.getObject("latest_day", LocalDate.class)));
        }, accountId);
        return result;
    }

    @Override
    public List<String> contentIdsRefreshedSince(UUID accountId, Instant since) {
        return jdbcTemplate.queryForList("""
                SELECT external_content_id FROM content_items
                WHERE platform_account_id = ? AND metadata_refreshed_at >= ?
                """, String.class, accountId, Timestamp.from(since));
    }

    @Override
    public int deletePublicDataCollectedBefore(short platformId, Instant cutoff) {
        Timestamp ts = Timestamp.from(cutoff);
        int metrics = jdbcTemplate.update("""
                DELETE FROM account_metrics m USING platform_accounts a
                WHERE m.platform_account_id = a.id AND a.platform_id = ? AND m.access_basis = 'PUBLIC' AND m.collected_at < ?
                """, platformId, ts);
        int content = jdbcTemplate.update("""
                DELETE FROM content_metrics cm USING content_items ci, platform_accounts a
                WHERE cm.content_item_id = ci.id AND ci.platform_account_id = a.id AND a.platform_id = ?
                  AND cm.access_basis = 'PUBLIC' AND cm.collected_at < ?
                """, platformId, ts);
        int items = jdbcTemplate.update("""
                DELETE FROM content_items ci USING platform_accounts a
                WHERE ci.platform_account_id = a.id AND a.platform_id = ? AND ci.access_basis = 'PUBLIC'
                  AND ci.metadata_refreshed_at < ?
                """, platformId, ts);
        return metrics + content + items;
    }

    @Override
    public int deleteAccountData(UUID accountId, AccessMode onlyBasis) {
        if (onlyBasis == null || onlyBasis == AccessMode.AUTHORIZED) {
            // Report jobs and watermarks describe authorized data: forget them so a reconnect reads it again.
            jdbcTemplate.update("DELETE FROM platform_account_sync_state WHERE platform_account_id = ?", accountId);
            jdbcTemplate.update("DELETE FROM account_data_availability WHERE platform_account_id = ?", accountId);
        }
        if (onlyBasis == null) {
            jdbcTemplate.update("DELETE FROM account_metric_samples WHERE platform_account_id = ?", accountId);
            int metrics = jdbcTemplate.update("DELETE FROM account_metrics WHERE platform_account_id = ?", accountId);
            int items = jdbcTemplate.update("DELETE FROM content_items WHERE platform_account_id = ?", accountId);
            return metrics + items;
        }
        jdbcTemplate.update("DELETE FROM account_metric_samples WHERE platform_account_id = ? AND access_basis = ?",
                accountId, onlyBasis.name());
        int metrics = jdbcTemplate.update("DELETE FROM account_metrics WHERE platform_account_id = ? AND access_basis = ?",
                accountId, onlyBasis.name());
        int contentMetrics = jdbcTemplate.update("""
                DELETE FROM content_metrics cm USING content_items ci
                WHERE cm.content_item_id = ci.id AND ci.platform_account_id = ? AND cm.access_basis = ?
                """, accountId, onlyBasis.name());
        int items = jdbcTemplate.update("DELETE FROM content_items WHERE platform_account_id = ? AND access_basis = ?",
                accountId, onlyBasis.name());
        return metrics + contentMetrics + items;
    }

    private static Array textArray(PreparedStatement ps, MetricRow row) throws SQLException {
        Connection connection = ps.getConnection();
        String[] flags = row.qualityFlags() == null ? new String[0] : row.qualityFlags().toArray(String[]::new);
        return connection.createArrayOf("text", flags);
    }

    private static String truncate(String value, int max) {
        return value == null ? null : value.length() > max ? value.substring(0, max) : value;
    }
}
