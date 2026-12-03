package com.dashboard.platform.integration.tiktok.controller;

import com.dashboard.platform.integration.tiktok.service.TikTokWebhookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** TikTok webhooks (no user session; authenticated by the client-secret HMAC in {@code TikTok-Signature}). */
@RestController
@RequiredArgsConstructor
@Tag(name = "Platform callbacks")
public class TikTokWebhookController {

    private final TikTokWebhookService webhookService;

    @PostMapping("/api/webhooks/tiktok")
    @SecurityRequirements
    @Operation(summary = "TikTok webhook",
            description = "Signed by TikTok (TikTok-Signature: t=…,s=… HMAC-SHA256 with the client secret). "
                    + "authorization.removed marks the TikTok account's connections revoked; other events are "
                    + "acknowledged. Answers 200 at once, 401 for an invalid or old signature.")
    public ResponseEntity<Void> event(@RequestHeader(name = "TikTok-Signature", required = false) String signature,
            @RequestBody(required = false) String body) {
        webhookService.handle(signature, body);
        return ResponseEntity.ok().build();
    }
}
