package com.dashboard.platform.integration.tiktok.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * TikTok Login Kit and Display API (v2) response shapes. OAuth answers are flat ({@code access_token}, … or
 * {@code error}, {@code error_description}, {@code log_id}); API answers carry {@code data} and an {@code error}
 * object whose {@code code} is {@code "ok"} on success.
 */
public final class TikTokDtos {

    private TikTokDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Token(@JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("refresh_expires_in") Long refreshExpiresIn,
            @JsonProperty("open_id") String openId,
            String scope,
            @JsonProperty("token_type") String tokenType) {

        @Override
        public String toString() {
            return "Token[accessToken=***, refreshToken=***, openId=" + openId + ", scope=" + scope + "]";
        }
    }

    /** {@code GET /v2/user/info/}: {@code data.user}. Fields are present only for the granted scopes. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserInfoData(User user) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record User(@JsonProperty("open_id") String openId,
            @JsonProperty("union_id") String unionId,
            @JsonProperty("avatar_url") String avatarUrl,
            @JsonProperty("avatar_url_100") String avatarUrl100,
            @JsonProperty("avatar_large_url") String avatarLargeUrl,
            @JsonProperty("display_name") String displayName,
            @JsonProperty("bio_description") String bioDescription,
            @JsonProperty("profile_deep_link") String profileDeepLink,
            @JsonProperty("is_verified") Boolean verified,
            String username,
            @JsonProperty("follower_count") Long followerCount,
            @JsonProperty("following_count") Long followingCount,
            @JsonProperty("likes_count") Long likesCount,
            @JsonProperty("video_count") Long videoCount) {
    }

    /** {@code POST /v2/video/list/} and {@code POST /v2/video/query/}: {@code data}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VideoPage(List<Video> videos, Long cursor, @JsonProperty("has_more") Boolean hasMore) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Video(String id,
            @JsonProperty("create_time") Long createTime,
            @JsonProperty("cover_image_url") String coverImageUrl,
            @JsonProperty("share_url") String shareUrl,
            @JsonProperty("video_description") String videoDescription,
            String title,
            Integer duration,
            @JsonProperty("view_count") Long viewCount,
            @JsonProperty("like_count") Long likeCount,
            @JsonProperty("comment_count") Long commentCount,
            @JsonProperty("share_count") Long shareCount) {
    }

    /** A webhook delivery; {@code content} is a JSON string (for {@code authorization.removed}: {@code {"reason": n}}). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebhookEvent(@JsonProperty("client_key") String clientKey, String event,
            @JsonProperty("create_time") Long createTime,
            @JsonProperty("user_openid") String userOpenId,
            String content) {
    }
}
