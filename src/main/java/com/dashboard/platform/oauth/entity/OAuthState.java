package com.dashboard.platform.oauth.entity;

import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.domain.PlatformCodeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A pending platform authorization. Only the SHA-256 hash of the {@code state} value is stored; the PKCE verifier
 * is encrypted; {@code bindingHash} ties the callback to the browser that started the flow. Single use, 10 minutes.
 */
@Entity
@Table(name = "oauth_states")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
public class OAuthState {

    @Id
    @Column(name = "state_hash", length = 64)
    @EqualsAndHashCode.Include
    private String stateHash;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Convert(converter = PlatformCodeConverter.class)
    @Column(name = "platform_id", nullable = false)
    @ToString.Include
    private PlatformCode platform;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ToString.Include
    private OAuthPurpose purpose;

    @Column(name = "connection_id")
    private UUID connectionId;

    @Column(name = "code_verifier_enc")
    private byte[] codeVerifierEnc;

    @Column(name = "binding_hash", nullable = false, length = 64)
    private String bindingHash;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "requested_scopes", nullable = false, columnDefinition = "text[]")
    @Builder.Default
    private List<String> requestedScopes = new ArrayList<>();

    @Column(name = "redirect_uri", nullable = false, length = 512)
    private String redirectUri;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;
}
