package com.dashboard.platform.metric.entity;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.PlatformCodeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * What a platform metric means and how it may be combined. Seeded by Liquibase per platform; read-only at runtime.
 */
@Entity
@Table(name = "metric_definitions")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
public class MetricDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Integer id;

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id", nullable = false)
    private PlatformCode platform;

    @Column(nullable = false, length = 100)
    @ToString.Include
    private String code;

    @Column(name = "api_name", nullable = false, length = 100)
    private String apiName;

    @Column(name = "source_api", nullable = false, length = 48)
    private String sourceApi;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private MetricCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MetricScope scope;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MetricKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Aggregation aggregation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MetricUnit unit;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "supported_periods", nullable = false, columnDefinition = "text[]")
    private List<String> supportedPeriods = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "access_requirement", nullable = false, length = 16)
    private AccessMode accessRequirement;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "required_scopes", nullable = false, columnDefinition = "text[]")
    private List<String> requiredScopes = new ArrayList<>();

    @Column(name = "numerator_code", length = 100)
    private String numeratorCode;

    @Column(name = "denominator_code", length = 100)
    private String denominatorCode;

    @Column(name = "dimension_key", length = 64)
    private String dimensionKey;

    @Column(name = "is_derived", nullable = false)
    private boolean derived;

    @Column(name = "is_headline", nullable = false)
    private boolean headline;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Column(name = "introduced_on")
    private LocalDate introducedOn;

    @Column(name = "deprecated_on")
    private LocalDate deprecatedOn;

    @Column(columnDefinition = "text")
    private String notes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public boolean isDeprecated() {
        return deprecatedOn != null && !deprecatedOn.isAfter(LocalDate.now());
    }
}
