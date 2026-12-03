package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/**
 * videos.list response (parts snippet, statistics, contentDetails, status, liveStreamingDetails;
 * https://developers.google.com/youtube/v3/docs/videos). Counts are JSON strings; a count the owner hid is absent.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubeVideoListResponse(List<Video> items) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Video(String id, Snippet snippet, YouTubeChannelListResponse.Statistics statistics,
            ContentDetails contentDetails, Status status, LiveStreamingDetails liveStreamingDetails) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Snippet(String title, String description, String publishedAt,
            YouTubeChannelListResponse.Thumbnails thumbnails) {
    }

    /** {@code duration} is ISO 8601 (PT4M13S, P1DT2H); P0D for a live stream that has not started. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContentDetails(String duration) {
    }

    /** {@code privacyStatus}: public, unlisted or private. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Status(String privacyStatus) {
    }

    /** Present only for upcoming, live and completed live broadcasts. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LiveStreamingDetails(String scheduledStartTime, String actualStartTime, String actualEndTime) {
    }
}
