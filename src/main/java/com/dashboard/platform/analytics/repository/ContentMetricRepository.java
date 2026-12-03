package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.analytics.entity.ContentMetric;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ContentMetricRepository extends JpaRepository<ContentMetric, Long> {

    /** Values of the given metrics of the given items between {@code from} and {@code asOf}, newest first. */
    @Query("""
            select m from ContentMetric m
            where m.contentItemId in :items and m.metricDefinitionId in :metrics
              and m.periodEnd <= :asOf and m.periodStart >= :from
            order by m.periodEnd desc
            """)
    List<ContentMetric> findSeriesForItems(@Param("items") Collection<UUID> itemIds,
            @Param("metrics") Collection<Integer> metricIds, @Param("from") LocalDate from,
            @Param("asOf") LocalDate asOf);

    /** The latest value per item and metric (snapshots, daily rates), leaving out the {@code excluded} metrics. */
    @Query(value = """
            SELECT DISTINCT ON (cm.content_item_id, cm.metric_definition_id) cm.* FROM content_metrics cm
            WHERE cm.content_item_id IN (:items) AND cm.metric_definition_id NOT IN (:excluded)
              AND cm.period_start >= :from AND cm.period_end <= :asOf
            ORDER BY cm.content_item_id, cm.metric_definition_id, cm.period_end DESC, cm.period_start DESC
            """, nativeQuery = true)
    List<ContentMetric> findLatestForItems(@Param("items") Collection<UUID> itemIds,
            @Param("excluded") Collection<Integer> excludedMetricIds, @Param("from") LocalDate from,
            @Param("asOf") LocalDate asOf);

    /** Totals of daily values per item and metric for the days {@code from}–{@code to}. */
    @Query(value = """
            SELECT cm.content_item_id AS contentItemId, cm.metric_definition_id AS metricDefinitionId,
                   sum(cm.value) AS total, bool_or('PROVISIONAL' = ANY (cm.quality_flags)) AS provisional
            FROM content_metrics cm
            WHERE cm.content_item_id IN (:items) AND cm.metric_definition_id IN (:metrics) AND cm.period_type = 'DAY'
              AND cm.period_start >= :from AND cm.period_start <= :to
            GROUP BY cm.content_item_id, cm.metric_definition_id
            """, nativeQuery = true)
    List<ContentMetricTotal> sumDailyForItems(@Param("items") Collection<UUID> itemIds,
            @Param("metrics") Collection<Integer> metricIds, @Param("from") LocalDate from, @Param("to") LocalDate to);
}
