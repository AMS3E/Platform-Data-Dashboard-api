package com.dashboard.platform.oauth.entity;

import com.dashboard.platform.common.entity.AuditableEntity;
import jakarta.persistence.Column;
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

/**
 * Encrypted platform tokens, stored apart from account information. Ciphertexts are AES-256-GCM with the row id
 * and column name as associated data, so they cannot be copied to another row. Never mapped to API responses.
 */
@Entity
@Table(name = "oauth_credentials")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@ToString(onlyExplicitlyIncluded = true)
public class OAuthCredential extends AuditableEntity {

    @Column(name = "connection_id", nullable = false, updatable = false)
    @ToString.Include
    private UUID connectionId;

    @Column(name = "platform_account_id", updatable = false)
    private UUID platformAccountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, updatable = false)
    @ToString.Include
    private CredentialKind kind;

    @Column(name = "access_token_enc", nullable = false)
    private byte[] accessTokenEnc;

    @Column(name = "refresh_token_enc")
    private byte[] refreshTokenEnc;

    @Column(name = "access_token_expires_at")
    private Instant accessTokenExpiresAt;

    @Column(name = "refresh_token_expires_at")
    private Instant refreshTokenExpiresAt;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(nullable = false, columnDefinition = "text[]")
    @Builder.Default
    private List<String> scopes = new ArrayList<>();

    @Column(name = "key_version", nullable = false)
    private short keyVersion;

    @Column(name = "last_refreshed_at")
    private Instant lastRefreshedAt;

    @Version
    private Long version;
}
