package com.dashboard.platform.integration.support.google;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** Google JSON error envelope (YouTube Data/Analytics, GA4 Data/Admin APIs). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GoogleApiError(Body error) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Body(int code, String message, String status, List<Item> errors) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String reason, String domain, String message) {
    }

    public String firstReason() {
        if (error == null || error.errors() == null || error.errors().isEmpty()) {
            return error == null ? null : error.status();
        }
        return error.errors().getFirst().reason();
    }
}
