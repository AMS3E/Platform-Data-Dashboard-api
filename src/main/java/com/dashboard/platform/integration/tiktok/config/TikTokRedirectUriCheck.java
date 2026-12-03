package com.dashboard.platform.integration.tiktok.config;

import com.dashboard.platform.config.AppProperties;
import java.net.URI;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Stops the application at startup when TIKTOK_REDIRECT_URI breaks TikTok's redirect URI rules or does not reach this
 * dashboard's callback, instead of failing later on TikTok's consent screen. Warns when the derived redirect URI is
 * plain http, which TikTok refuses (local development needs an https tunnel).
 */
@Slf4j
@Component
public class TikTokRedirectUriCheck implements InitializingBean {

    private final TikTokProperties properties;
    private final AppProperties appProperties;

    public TikTokRedirectUriCheck(TikTokProperties properties, AppProperties appProperties) {
        this.properties = properties;
        this.appProperties = appProperties;
    }

    @Override
    public void afterPropertiesSet() {
        URI redirect = properties.verifyRedirectUri(appProperties.publicBaseUrl());
        if (!properties.isConfigured()) {
            return;
        }
        if (!"https".equalsIgnoreCase(redirect.getScheme())) {
            log.warn("TikTok sign-in uses redirect URI {}, but TikTok accepts only https:// redirect URIs. Set "
                    + "TIKTOK_REDIRECT_URI to an https tunnel URL (for example https://<your-ngrok-domain>{}) and "
                    + "register it in the TikTok developer portal.", redirect, TikTokProperties.CALLBACK_PATH);
        } else if (TikTokProperties.isRelayed(redirect, appProperties.publicBaseUrl())) {
            log.info("TikTok sign-in uses redirect URI {}; callbacks arriving there are relayed to {}", redirect,
                    appProperties.publicBaseUrl());
        } else {
            log.info("TikTok sign-in uses redirect URI {}", redirect);
        }
    }
}
