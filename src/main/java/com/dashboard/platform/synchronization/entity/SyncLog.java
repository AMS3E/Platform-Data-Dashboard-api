package com.dashboard.platform.synchronization.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** One step of a sync job: an API call, rate limit, retry, token refresh or completion. Never holds secrets. */
@Entity
@Table(name = "sync_logs")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
public class SyncLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private Long id;

    @Column(name = "sync_job_id", nullable = false)
    private UUID syncJobId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private LogLevel level;

    @Column(nullable = false, length = 32)
    @ToString.Include
    private String event;

    @Column(name = "http_method", length = 8)
    private String httpMethod;

    @Column(length = 255)
    private String endpoint;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Column(name = "platform_error_code", length = 64)
    private String platformErrorCode;

    @Column(name = "duration_ms")
    private Integer durationMs;

    @Column(length = 1000)
    private String message;
}
