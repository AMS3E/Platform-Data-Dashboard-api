package com.dashboard.platform.integration.facebook.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Response format Meta requires from the data deletion request callback. */
public record DataDeletionCallbackResponse(String url, @JsonProperty("confirmation_code") String confirmationCode) {
}
