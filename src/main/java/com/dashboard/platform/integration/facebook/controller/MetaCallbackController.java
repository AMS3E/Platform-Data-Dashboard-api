package com.dashboard.platform.integration.facebook.controller;

import com.dashboard.platform.integration.facebook.dto.response.DataDeletionCallbackResponse;
import com.dashboard.platform.integration.facebook.dto.response.DataDeletionStatusResponse;
import com.dashboard.platform.integration.facebook.service.MetaCallbackService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Meta platform callbacks (no user session; authenticated by the app-secret signature of signed_request). */
@RestController
@RequiredArgsConstructor
@Tag(name = "Platform callbacks")
public class MetaCallbackController {

    private final MetaCallbackService metaCallbackService;

    @PostMapping(path = "/api/webhooks/meta/deauthorize", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @Operation(summary = "Meta deauthorize callback", description = "Disconnects the Facebook user's connections.")
    public ResponseEntity<Void> deauthorize(@RequestParam("signed_request") String signedRequest) {
        metaCallbackService.deauthorize(signedRequest);
        return ResponseEntity.ok().build();
    }

    @PostMapping(path = "/api/webhooks/meta/data-deletion", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Meta data deletion request callback",
            description = "Deletes the Facebook user's credentials and collected data; returns a status URL and code.")
    public DataDeletionCallbackResponse dataDeletion(@RequestParam("signed_request") String signedRequest) {
        return metaCallbackService.requestDeletion(signedRequest);
    }

    @GetMapping("/api/public/data-deletion/{code}")
    @Operation(summary = "Data deletion status", description = "Public status page for a deletion confirmation code.")
    public DataDeletionStatusResponse deletionStatus(@PathVariable String code) {
        return metaCallbackService.deletionStatus(code);
    }
}
