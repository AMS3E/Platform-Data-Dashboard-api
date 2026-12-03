package com.dashboard.platform.analytics.entity;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One historical account-level value. Rows are written by natural-key upsert (see AccountMetricRepositoryImpl),
 * so this entity is read-only in the application.
 */
@Entity
@Table(name = "account_metrics")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
public class AccountMetric {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(name = "platform_account_id", nullable = false)
    private UUID platformAccountId;

    @Column(name = "metric_definition_id", nullable = false)
    @ToString.Include
    private Integer metricDefinitionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 16)
    private PeriodType periodType;

    @Column(name = "period_start", nullable = false)
    @ToString.Include
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false)
    private LocalDate periodEnd;

    @Column(name = "dimension_key", nullable = false, length = 64)
    private String dimensionKey;

    @Column(name = "dimension_value", nullable = false, length = 255)
    private String dimensionValue;

    @Column(nullable = false, precision = 20, scale = 4)
    private BigDecimal value;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_basis", nullable = false, length = 16)
    private AccessMode accessBasis;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "quality_flags", nullable = false, columnDefinition = "text[]")
    private List<String> qualityFlags = new ArrayList<>();

    @Column(name = "first_collected_at", nullable = false)
    private Instant firstCollectedAt;

    @Column(name = "collected_at", nullable = false)
    private Instant collectedAt;

    @Column(name = "sync_job_id")
    private UUID syncJobId;
}
