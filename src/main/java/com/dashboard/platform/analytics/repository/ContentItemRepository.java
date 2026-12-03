package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.analytics.entity.ContentItem;
import com.dashboard.platform.common.domain.ContentType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ContentItemRepository extends JpaRepository<ContentItem, UUID> {

    @Query("""
            select c from ContentItem c
            where c.platformAccountId in :accounts and c.removedAt is null and c.contentType in :types
              and (:filterTitle = false or lower(c.title) like :pattern escape '\\')
              and (:filterPublished = false or (c.publishedAt >= :publishedFrom and c.publishedAt < :publishedBefore))
            """)
    Page<ContentItem> findForAccounts(@Param("accounts") Collection<UUID> accountIds,
            @Param("types") Collection<ContentType> types, @Param("filterTitle") boolean filterTitle,
            @Param("pattern") String pattern, @Param("filterPublished") boolean filterPublished,
            @Param("publishedFrom") Instant publishedFrom, @Param("publishedBefore") Instant publishedBefore,
            Pageable pageable);

    /** Content ordered by the latest snapshot (up to {@code asOf}) of the given view metrics, largest first. */
    @Query(value = """
            SELECT ci.* FROM content_items ci
            LEFT JOIN LATERAL (
                SELECT cm.value FROM content_metrics cm
                WHERE cm.content_item_id = ci.id AND cm.metric_definition_id IN (:viewMetricIds)
                  AND cm.period_start <= CASE WHEN ci.platform_account_id IN (:snapshotAccounts)
                                              THEN CAST(:snapshotAsOf AS date) ELSE CAST(:asOf AS date) END
                ORDER BY cm.period_start DESC LIMIT 1) v ON TRUE
            WHERE ci.platform_account_id IN (:accounts) AND ci.removed_at IS NULL AND ci.content_type IN (:types)
              AND (:filterTitle = FALSE OR lower(ci.title) LIKE :pattern ESCAPE '\\')
              AND (:filterPublished = FALSE OR (ci.published_at >= :publishedFrom AND ci.published_at < :publishedBefore))
            ORDER BY v.value DESC NULLS LAST, ci.published_at DESC NULLS LAST, ci.id
            """, countQuery = """
            SELECT count(*) FROM content_items ci
            WHERE ci.platform_account_id IN (:accounts) AND ci.removed_at IS NULL AND ci.content_type IN (:types)
              AND (:filterTitle = FALSE OR lower(ci.title) LIKE :pattern ESCAPE '\\')
              AND (:filterPublished = FALSE OR (ci.published_at >= :publishedFrom AND ci.published_at < :publishedBefore))
            """, nativeQuery = true)
    Page<ContentItem> findForAccountsByViews(@Param("accounts") Collection<UUID> accountIds,
            @Param("types") Collection<String> types, @Param("viewMetricIds") Collection<Integer> viewMetricIds,
            @Param("asOf") LocalDate asOf, @Param("snapshotAccounts") Collection<UUID> snapshotAccounts,
            @Param("snapshotAsOf") LocalDate snapshotAsOf, @Param("filterTitle") boolean filterTitle,
            @Param("pattern") String pattern, @Param("filterPublished") boolean filterPublished,
            @Param("publishedFrom") Instant publishedFrom, @Param("publishedBefore") Instant publishedBefore,
            Pageable pageable);

    /**
     * Per metric, the sum of each item's latest value between {@code from} and {@code asOf} (lifetime counts such as
     * TikTok's views per video), over the items the filters select, with how many items had a value.
     */
    @Query(value = """
            SELECT latest.metric_definition_id AS metricDefinitionId, sum(latest.value) AS total, count(*) AS items
            FROM content_items ci
            CROSS JOIN LATERAL (
                SELECT DISTINCT ON (cm.metric_definition_id) cm.metric_definition_id, cm.value
                FROM content_metrics cm
                WHERE cm.content_item_id = ci.id AND cm.metric_definition_id IN (:metrics)
                  AND cm.period_start >= :from AND cm.period_end <= :asOf
                ORDER BY cm.metric_definition_id, cm.period_end DESC, cm.period_start DESC) latest
            WHERE ci.platform_account_id IN (:accounts) AND ci.removed_at IS NULL AND ci.content_type IN (:types)
              AND (:filterTitle = FALSE OR lower(ci.title) LIKE :pattern ESCAPE '\\')
              AND (:filterPublished = FALSE OR (ci.published_at >= :publishedFrom AND ci.published_at < :publishedBefore))
            GROUP BY latest.metric_definition_id
            """, nativeQuery = true)
    List<ContentMetricSum> sumLatestForAccounts(@Param("accounts") Collection<UUID> accountIds,
            @Param("types") Collection<String> types, @Param("metrics") Collection<Integer> metricIds,
            @Param("from") LocalDate from, @Param("asOf") LocalDate asOf, @Param("filterTitle") boolean filterTitle,
            @Param("pattern") String pattern, @Param("filterPublished") boolean filterPublished,
            @Param("publishedFrom") Instant publishedFrom, @Param("publishedBefore") Instant publishedBefore);

    /** Items published per day (in {@code zone}) between {@code publishedFrom} and {@code publishedBefore}. */
    @Query(value = """
            SELECT to_char(timezone(:zone, ci.published_at), 'YYYY-MM-DD') AS day, count(*) AS items
            FROM content_items ci
            WHERE ci.platform_account_id = :account AND ci.removed_at IS NULL AND ci.content_type IN (:types)
              AND ci.published_at >= :publishedFrom AND ci.published_at < :publishedBefore
            GROUP BY 1
            """, nativeQuery = true)
    List<PublishedDayCount> countPublishedPerDay(@Param("account") UUID accountId, @Param("types") Collection<String> types,
            @Param("zone") String zone, @Param("publishedFrom") Instant publishedFrom,
            @Param("publishedBefore") Instant publishedBefore);

    /**
     * Per publication day (in {@code zone}) and metric, the sum of each item's latest value between {@code from} and
     * {@code asOf} (lifetime counts), over the items published between {@code publishedFrom} and {@code publishedBefore}.
     */
    @Query(value = """
            SELECT to_char(timezone(:zone, ci.published_at), 'YYYY-MM-DD') AS day,
                   latest.metric_definition_id AS metricDefinitionId, sum(latest.value) AS total, count(*) AS items
            FROM content_items ci
            CROSS JOIN LATERAL (
                SELECT DISTINCT ON (cm.metric_definition_id) cm.metric_definition_id, cm.value
                FROM content_metrics cm
                WHERE cm.content_item_id = ci.id AND cm.metric_definition_id IN (:metrics)
                  AND cm.period_start >= :from AND cm.period_end <= :asOf
                ORDER BY cm.metric_definition_id, cm.period_end DESC, cm.period_start DESC) latest
            WHERE ci.platform_account_id = :account AND ci.removed_at IS NULL AND ci.content_type IN (:types)
              AND ci.published_at >= :publishedFrom AND ci.published_at < :publishedBefore
            GROUP BY 1, 2
            """, nativeQuery = true)
    List<PublishedDaySum> sumLatestPerPublishedDay(@Param("account") UUID accountId,
            @Param("types") Collection<String> types, @Param("metrics") Collection<Integer> metricIds,
            @Param("from") LocalDate from, @Param("asOf") LocalDate asOf, @Param("zone") String zone,
            @Param("publishedFrom") Instant publishedFrom, @Param("publishedBefore") Instant publishedBefore);
}
