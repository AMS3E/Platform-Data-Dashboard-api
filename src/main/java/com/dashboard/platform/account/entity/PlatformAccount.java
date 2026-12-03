package com.dashboard.platform.account.entity;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.AccountType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.PlatformCodeConverter;
import com.dashboard.platform.common.entity.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A Facebook Page, YouTube channel, TikTok account or GA4 property tracked by one user. Credentials live in
 * oauth_credentials, never here. {@code connectionId} is null for public-only (API key) tracking.
 */
@Entity
@Table(name = "platform_accounts")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@ToString(onlyExplicitlyIncluded = true)
public class PlatformAccount extends AuditableEntity {

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id", nullable = false, updatable = false)
    @ToString.Include
    private PlatformCode platform;

    @Column(name = "connection_id")
    private UUID connectionId;

    @Column(name = "external_account_id", nullable = false, updatable = false)
    @ToString.Include
    private String externalAccountId;

    @Column(name = "external_parent_id")
    private String externalParentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 32, updatable = false)
    private AccountType accountType;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_mode", nullable = false, length = 16)
    private AccessMode accessMode;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    private String handle;

    @Column(name = "avatar_url", length = 2048)
    private String avatarUrl;

    /** The account's description as the platform returns it (YouTube: the channel description). */
    @Column(columnDefinition = "text")
    private String description;

    /** ISO 3166-1 alpha-2 country the owner set on the platform, when it reports one. */
    @Column(name = "country_code", length = 2)
    private String countryCode;

    /** The day the account was created on the platform. */
    @Column(name = "platform_created_on")
    private LocalDate platformCreatedOn;

    @Column(name = "reporting_timezone", nullable = false, length = 64)
    private String reportingTimezone;

    @Column(name = "currency_code", length = 3)
    private String currencyCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @ToString.Include
    private AccountStatus status;

    @Column(name = "status_reason", length = 500)
    private String statusReason;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "available_permissions", nullable = false, columnDefinition = "text[]")
    @Builder.Default
    private List<String> availablePermissions = new ArrayList<>();

    @Column(name = "history_available_from")
    private LocalDate historyAvailableFrom;

    /**
     * Latest day with stored daily values (the latest successfully stored reporting date): platforms publish recent
     * days late (YouTube about two to three days).
     */
    @Column(name = "data_available_through")
    private LocalDate dataAvailableThrough;

    /** When a full sync (statistics, daily analytics, content) last finished, successfully or not. */
    @Column(name = "last_sync_at")
    private Instant lastSyncAt;

    /** When any sync, including a statistics-only refresh, last succeeded. */
    @Column(name = "last_successful_sync_at")
    private Instant lastSuccessfulSyncAt;

    /** When current statistics (counts, name, avatar) were last retrieved. */
    @Column(name = "statistics_synced_at")
    private Instant statisticsSyncedAt;

    /** When current statistics were last asked for, successfully or not (schedules the next refresh). */
    @Column(name = "statistics_attempted_at")
    private Instant statisticsAttemptedAt;

    /** Why the last statistics read failed; null after a success. */
    @Column(name = "statistics_error", length = 500)
    private String statisticsError;

    /** When the current statistics of the account's content (video views, likes, comments) were last retrieved. */
    @Column(name = "content_statistics_synced_at")
    private Instant contentStatisticsSyncedAt;

    /** When content statistics were last asked for, successfully or not (schedules the next refresh). */
    @Column(name = "content_statistics_attempted_at")
    private Instant contentStatisticsAttemptedAt;

    /** Why the last content-statistics read failed; null after a success. */
    @Column(name = "content_statistics_error", length = 500)
    private String contentStatisticsError;

    /** When daily analytics were last read from the platform successfully (not the date of the data). */
    @Column(name = "analytics_synced_at")
    private Instant analyticsSyncedAt;

    /** Why the last daily-analytics read failed; null after a success. */
    @Column(name = "analytics_error", length = 500)
    private String analyticsError;

    /** Newest day the platform returned in the last daily-analytics read (its latest available reporting date). */
    @Column(name = "latest_reported_date")
    private LocalDate latestReportedDate;

    /** First day the platform had not published at the last daily-analytics read; null when nothing was pending. */
    @Column(name = "pending_reporting_from")
    private LocalDate pendingReportingFrom;

    /** Last day asked for at the last daily-analytics read while days were pending (that run's "today"). */
    @Column(name = "pending_reporting_to")
    private LocalDate pendingReportingTo;

    @Column(name = "removed_at")
    private Instant removedAt;

    @Version
    private Long version;

    public ZoneId zoneId() {
        try {
            return ZoneId.of(reportingTimezone);
        } catch (RuntimeException e) {
            return ZoneId.of("UTC");
        }
    }

    public boolean isRemoved() {
        return removedAt != null;
    }

    /**
     * Changes whenever daily analytics were read again: part of the cache key of values derived from them (period
     * totals, audience), so a statistics-only refresh does not make them stale.
     */
    public Instant analyticsDataVersion() {
        return analyticsSyncedAt != null ? analyticsSyncedAt : lastSuccessfulSyncAt;
    }

    public boolean isSyncable() {
        return removedAt == null && (status == AccountStatus.ACTIVE || status == AccountStatus.SYNC_FAILING);
    }
}
