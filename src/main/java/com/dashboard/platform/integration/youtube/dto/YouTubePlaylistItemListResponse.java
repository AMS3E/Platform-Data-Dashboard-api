package com.dashboard.platform.integration.youtube.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** playlistItems.list response (uploads playlist). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record YouTubePlaylistItemListResponse(List<Item> items, String nextPageToken) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(ContentDetails contentDetails) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContentDetails(String videoId, String videoPublishedAt) {
    }
}
