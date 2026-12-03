package com.dashboard.platform.integration.tiktok.service;

/**
 * TikTok webhooks. Each delivery is signed by TikTok with the app's client secret ({@code TikTok-Signature:
 * t=<unix seconds>,s=<hex HMAC-SHA256 of "t.body">}); deliveries are at least once, so handling is idempotent.
 */
public interface TikTokWebhookService {

    /**
     * Verifies the signature and its age, then handles the event: {@code authorization.removed} marks the TikTok
     * account's connections revoked (data kept, Reconnect restores them); other events are acknowledged and ignored.
     * Throws an {@code UnauthorizedException} when the delivery is not signed by TikTok for this app.
     */
    void handle(String signatureHeader, String rawBody);
}
