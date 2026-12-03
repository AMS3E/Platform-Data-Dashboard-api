package com.dashboard.platform.analytics.entity;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.ContentType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** A video, post or GA4 page path. Written by upsert in ContentItemRepositoryImpl; read-only here. */
@Entity
@Table(name = "content_items")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString(onlyExplicitlyIncluded = true)
public class ContentItem {

    @Id
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "platform_account_id", nullable = false)
    private UUID platformAccountId;

    @Column(name = "external_content_id", nullable = false)
    @ToString.Include
    private String externalContentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "content_type", nullable = false, length = 16)
    private ContentType contentType;

    @Column(length = 1000)
    private String title;

    /** The platform's text for the item (a TikTok caption, a YouTube description); null when it has none. */
    @Column(columnDefinition = "text")
    private String description;

    @Column(length = 2048)
    private String permalink;

    @Column(name = "thumbnail_url", length = 2048)
    private String thumbnailUrl;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_basis", nullable = false, length = 16)
    private AccessMode accessBasis;

    @Column(name = "metadata_refreshed_at", nullable = false)
    private Instant metadataRefreshedAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
