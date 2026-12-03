package com.dashboard.platform.synchronization.entity;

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
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/**
 * A synchronisation run and, while QUEUED/RUNNING, an entry of the work queue. Inserted through
 * SyncJobQueueRepository (duplicate-safe); state transitions are applied through JPA.
 */
@Entity
@Table(name = "sync_jobs")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@ToString(onlyExplicitlyIncluded = true)
public class SyncJob extends AuditableEntity {

    @Column(name = "owner_user_id")
    private UUID ownerUserId;

    @Column(name = "platform_account_id")
    private UUID platformAccountId;

    @Column(name = "connection_id")
    private UUID connectionId;

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id")
    private PlatformCode platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", nullable = false, length = 32)
    @ToString.Include
    private SyncJobType jobType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SyncTrigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ToString.Include
    private SyncStatus status;

    @Column(nullable = false)
    private short priority;

    @Column(name = "requested_by_user_id")
    private UUID requestedByUserId;

    @Column(name = "range_start")
    private LocalDate rangeStart;

    @Column(name = "range_end")
    private LocalDate rangeEnd;

    /** First day the platform returned daily values for in the job's daily-analytics step (null: none returned). */
    @Column(name = "reported_from")
    private LocalDate reportedFrom;

    /** Last day the platform returned daily values for in that step: how far it had released when the job ran. */
    @Column(name = "reported_to")
    private LocalDate reportedTo;

    @Column(columnDefinition = "text")
    private String cursor;

    @Column(nullable = false)
    private short attempt;

    @Column(name = "max_attempts", nullable = false)
    private short maxAttempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "locked_by", length = 100)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "records_written", nullable = false)
    private int recordsWritten;

    @Column(name = "api_calls", nullable = false)
    private int apiCalls;

    @Column(name = "quota_units", nullable = false)
    private int quotaUnits;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    @Version
    private Long version;

    public boolean isActive() {
        return status == SyncStatus.QUEUED || status == SyncStatus.RUNNING;
    }
}
