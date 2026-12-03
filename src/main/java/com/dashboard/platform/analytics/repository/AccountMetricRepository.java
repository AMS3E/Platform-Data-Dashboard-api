package com.dashboard.platform.analytics.repository;

import com.dashboard.platform.analytics.entity.AccountMetric;
import com.dashboard.platform.common.domain.PeriodType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountMetricRepository extends JpaRepository<AccountMetric, Long> {

    @Query("""
            select m from AccountMetric m
            where m.platformAccountId = :account and m.metricDefinitionId in :metrics
              and m.periodType = :periodType and m.periodStart >= :from and m.periodStart <= :to
            order by m.periodStart
            """)
    List<AccountMetric> findSeries(@Param("account") UUID accountId, @Param("metrics") Collection<Integer> metricIds,
            @Param("periodType") PeriodType periodType, @Param("from") LocalDate from, @Param("to") LocalDate to);

    /** Latest snapshot on or before {@code asOf}, not older than {@code notBefore}. */
    Optional<AccountMetric> findFirstByPlatformAccountIdAndMetricDefinitionIdAndPeriodTypeAndDimensionKeyAndPeriodStartBetweenOrderByPeriodStartDesc(
            UUID accountId, Integer metricId, PeriodType periodType, String dimensionKey, LocalDate notBefore,
            LocalDate asOf);

    /** A stored value for exactly this period (e.g. a GA4 month or a Facebook 28-day window). */
    Optional<AccountMetric> findFirstByPlatformAccountIdAndMetricDefinitionIdAndPeriodStartAndPeriodEndAndDimensionKey(
            UUID accountId, Integer metricId, LocalDate periodStart, LocalDate periodEnd, String dimensionKey);
}
