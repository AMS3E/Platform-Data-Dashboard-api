package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** channels.list response (https://developers.google.com/youtube/v3/docs/channels). Counts are JSON strings. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubeChannelListResponse(List<Channel> items, String nextPageToken) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Channel(String id, Snippet snippet, Statistics statistics, ContentDetails contentDetails) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Snippet(String title, String description, String customUrl, String country, Thumbnails thumbnails,
            String publishedAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Thumbnails(@JsonProperty("default") Thumbnail defaultThumbnail, Thumbnail medium, Thumbnail high) {

        public String bestUrl() {
            Thumbnail t = medium != null ? medium : defaultThumbnail != null ? defaultThumbnail : high;
            return t == null ? null : t.url();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Thumbnail(String url) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Statistics(String viewCount, String subscriberCount, Boolean hiddenSubscriberCount,
            String videoCount, String likeCount, String commentCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContentDetails(RelatedPlaylists relatedPlaylists) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RelatedPlaylists(String uploads) {
    }
}
