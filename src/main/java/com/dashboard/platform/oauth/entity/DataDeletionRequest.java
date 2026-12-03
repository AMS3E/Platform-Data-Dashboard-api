package com.dashboard.platform.oauth.entity;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.PlatformCodeConverter;
import com.dashboard.platform.common.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** A Meta data-deletion callback request, trackable by its confirmation code. */
@Entity
@Table(name = "data_deletion_requests")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@ToString(onlyExplicitlyIncluded = true)
public class DataDeletionRequest extends BaseEntity {

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id", nullable = false)
    private PlatformCode platform;

    @Column(name = "external_user_id", nullable = false)
    private String externalUserId;

    @Column(name = "confirmation_code", nullable = false, unique = true, length = 64)
    @ToString.Include
    private String confirmationCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ToString.Include
    private DeletionStatus status;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "completed_at")
    private Instant completedAt;
}
