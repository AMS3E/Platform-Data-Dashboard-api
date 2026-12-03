package com.dashboard.platform.integration.tiktok.service.impl;

import com.dashboard.platform.audit.AuditActions;
import com.dashboard.platform.audit.dto.request.AuditEventRequest;
import com.dashboard.platform.audit.entity.ActorType;
import com.dashboard.platform.audit.entity.AuditOutcome;
import com.dashboard.platform.audit.service.AuditLogService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.exception.UnauthorizedException;
import com.dashboard.platform.common.util.Hashing;
import com.dashboard.platform.integration.tiktok.config.TikTokProperties;
import com.dashboard.platform.integration.tiktok.dto.TikTokDtos;
import com.dashboard.platform.integration.tiktok.service.TikTokWebhookService;
import com.dashboard.platform.platform.service.PlatformConnectionService;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
public class TikTokWebhookServiceImpl implements TikTokWebhookService {

    static final String AUTHORIZATION_REMOVED = "authorization.removed";
    /** {@code reason} values of {@code authorization.removed}, as TikTok documents them. */
    private static final Map<Integer, String> REMOVAL_REASONS = Map.of(
            0, "for an unknown reason",
            1, "because the account holder disconnected the app in TikTok",
            2, "because the TikTok account was deleted",
            3, "because the account holder's age changed",
            4, "because the TikTok account was banned",
            5, "because the app's authorization was revoked by the developer");

    private final TikTokProperties properties;
    private final PlatformConnectionService connectionService;
    private final AuditLogService auditLogService;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public TikTokWebhookServiceImpl(TikTokProperties properties, PlatformConnectionService connectionService,
            AuditLogService auditLogService, JsonMapper jsonMapper, Clock clock) {
        this.properties = properties;
        this.connectionService = connectionService;
        this.auditLogService = auditLogService;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    @Override
    public void handle(String signatureHeader, String rawBody) {
        String body = rawBody == null ? "" : rawBody;
        verify(signatureHeader, body);
        TikTokDtos.WebhookEvent event;
        try {
            event = jsonMapper.readValue(body, TikTokDtos.WebhookEvent.class);
        } catch (RuntimeException e) {
            log.warn("A signed TikTok webhook had a body that is not valid JSON; ignored");
            return;
        }
        if (event.clientKey() != null && properties.clientKey() != null
                && !event.clientKey().equals(properties.clientKey())) {
            log.warn("A TikTok webhook for another client key was ignored");
            return;
        }
        if (!AUTHORIZATION_REMOVED.equals(event.event())) {
            log.info("TikTok webhook event {} acknowledged (not used by the dashboard)", safe(event.event()));
            return;
        }
        if (event.userOpenId() == null || event.userOpenId().isBlank()) {
            log.warn("A TikTok authorization.removed event without user_openid was ignored");
            return;
        }
        Integer code = reason(event.content());
        String message = "TikTok reports that this account withdrew the dashboard's access "
                + REMOVAL_REASONS.getOrDefault(code == null ? 0 : code, REMOVAL_REASONS.get(0))
                + ". Reconnect the TikTok account to resume synchronisation.";
        int affected = connectionService.markRevokedByPlatform(PlatformCode.TIKTOK, event.userOpenId(), message);
        log.info("TikTok authorization.removed processed ({} connections marked revoked)", affected);
    }

    /** {@code TikTok-Signature: t=<seconds>,s=<hex>}: HMAC-SHA256 with the client secret over {@code t + "." + body}. */
    private void verify(String header, String body) {
        if (properties.clientSecret() == null) {
            throw reject("TikTok is not configured on this server (no client secret to check the signature with).");
        }
        String timestamp = null;
        String signature = null;
        if (header != null) {
            for (String part : header.split(",")) {
                int eq = part.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = part.substring(0, eq).trim();
                String value = part.substring(eq + 1).trim();
                if ("t".equals(key)) {
                    timestamp = value;
                } else if ("s".equals(key)) {
                    signature = value;
                }
            }
        }
        if (timestamp == null || signature == null) {
            throw reject("The TikTok-Signature header is missing or malformed.");
        }
        Instant signedAt;
        try {
            signedAt = Instant.ofEpochSecond(Long.parseLong(timestamp));
        } catch (NumberFormatException | java.time.DateTimeException e) {
            throw reject("The TikTok-Signature timestamp is not valid.");
        }
        if (Duration.between(signedAt, clock.instant()).abs().compareTo(properties.webhookTolerance()) > 0) {
            throw reject("The TikTok webhook signature is too old (possible replay).");
        }
        String expected = hmacSha256Hex(properties.clientSecret(), timestamp + "." + body);
        if (!Hashing.constantTimeEquals(expected, signature.toLowerCase(java.util.Locale.ROOT))) {
            throw reject("The TikTok webhook signature does not match.");
        }
    }

    private UnauthorizedException reject(String message) {
        log.warn("TikTok webhook rejected: {}", message);
        auditLogService.record(new AuditEventRequest(ActorType.PLATFORM_CALLBACK, null,
                AuditActions.OAUTH_CALLBACK_REJECTED, "PLATFORM", PlatformCode.TIKTOK.name(), AuditOutcome.DENIED,
                Map.of("reason", "invalid webhook signature")));
        return new UnauthorizedException("invalid-webhook-signature", message);
    }

    /** {@code content} is a JSON string such as {@code {"reason": 1}}. */
    private Integer reason(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        try {
            Object reason = jsonMapper.readValue(content, Map.class).get("reason");
            return reason instanceof Number number ? number.intValue() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String hmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    private static String safe(String value) {
        return value != null && value.length() <= 64 && value.matches("[A-Za-z0-9_.-]+") ? value : "unrecognized";
    }
}
