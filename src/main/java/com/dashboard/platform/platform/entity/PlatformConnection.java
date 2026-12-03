package com.dashboard.platform.platform.entity;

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

/** One OAuth authorization granted to the application by a platform identity, owned by a dashboard user. */
@Entity
@Table(name = "platform_connections")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@ToString(onlyExplicitlyIncluded = true)
public class PlatformConnection extends AuditableEntity {

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id", nullable = false, updatable = false)
    @ToString.Include
    private PlatformCode platform;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Column(name = "external_user_id", nullable = false)
    private String externalUserId;

    @Column(name = "external_user_name")
    private String externalUserName;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "granted_scopes", nullable = false, columnDefinition = "text[]")
    @Builder.Default
    private List<String> grantedScopes = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @ToString.Include
    private ConnectionStatus status;

    @Column(name = "status_reason", length = 500)
    private String statusReason;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    @Column(name = "last_validated_at")
    private Instant lastValidatedAt;

    @Column(name = "disconnected_at")
    private Instant disconnectedAt;

    @Version
    private Long version;

    public boolean isUsable() {
        return status == ConnectionStatus.ACTIVE || status == ConnectionStatus.INSUFFICIENT_SCOPE;
    }
}
