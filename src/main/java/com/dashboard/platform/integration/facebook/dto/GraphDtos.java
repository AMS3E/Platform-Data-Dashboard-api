package com.dashboard.platform.integration.facebook.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Meta Graph API response shapes used by the Facebook integration. */
public final class GraphDtos {

    private GraphDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenResponse(@JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType, @JsonProperty("expires_in") Long expiresIn) {

        @Override
        public String toString() {
            return "TokenResponse[accessToken=***, expiresIn=" + expiresIn + "]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Me(String id, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Permission(String permission, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PermissionList(List<Permission> data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Paging(Cursors cursors, String next) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cursors(String before, String after) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Picture(PictureData data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PictureData(String url) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(String id, String name, String username, Picture picture, List<String> tasks,
            @JsonProperty("access_token") String accessToken, @JsonProperty("fan_count") Long fanCount,
            @JsonProperty("followers_count") Long followersCount) {

        @Override
        public String toString() {
            return "Page[id=" + id + ", name=" + name + ", accessToken=***]";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PageList(List<Page> data, Paging paging) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InsightValue(Object value, @JsonProperty("end_time") String endTime) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Insight(String name, String period, List<InsightValue> values) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InsightList(List<Insight> data, Paging paging) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Post(String id, String message, @JsonProperty("created_time") String createdTime,
            @JsonProperty("permalink_url") String permalinkUrl, @JsonProperty("full_picture") String fullPicture,
            InsightList insights, Comments comments, Shares shares) {
    }

    /** {@code comments.summary(true).limit(0)}: only the total count is read, never comment content. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Comments(Summary summary) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Summary(@JsonProperty("total_count") Long totalCount) {
        }
    }

    /** {@code shares}: absent when a post has never been shared. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Shares(Long count) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PostList(List<Post> data, Paging paging) {
    }

    /**
     * {@code GET /debug_token}: who the token belongs to and when it stops working. Times are Unix seconds;
     * {@code expires_at = 0} means the token itself does not expire. {@code data_access_expires_at} is when Meta stops
     * sharing the person's data with the app (90 days after they last used it), even for tokens that never expire.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DebugToken(Data data) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        /** {@code type}: USER for a person's token, SYSTEM_USER for a Business system user's token, PAGE, APP. */
        public record Data(@JsonProperty("app_id") String appId, @JsonProperty("user_id") String userId,
                @JsonProperty("is_valid") Boolean valid, @JsonProperty("expires_at") Long expiresAt,
                @JsonProperty("data_access_expires_at") Long dataAccessExpiresAt, List<String> scopes,
                @JsonProperty("granular_scopes") List<GranularScope> granularScopes, String type) {
        }

        /** {@code target_ids} lists the Pages a Page permission was granted for; absent when it covers all of them. */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record GranularScope(String scope, @JsonProperty("target_ids") List<String> targetIds) {
        }
    }

    /** Payload of a Meta {@code signed_request} (deauthorize / data-deletion callbacks). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SignedRequestPayload(String algorithm, @JsonProperty("issued_at") Long issuedAt,
            @JsonProperty("user_id") String userId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GraphError(Body error) {

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Body(String message, String type, Integer code, @JsonProperty("error_subcode") Integer errorSubcode) {
        }
    }
}
