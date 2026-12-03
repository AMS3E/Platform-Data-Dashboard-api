package com.dashboard.platform.integration.facebook.config;

import com.dashboard.platform.config.AppProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Stops the application at startup when FACEBOOK_REDIRECT_URI disagrees with PUBLIC_BASE_URL (it may only be the
 * callback on PUBLIC_BASE_URL or its https:// form), instead of failing later on Facebook's login screen ("URL
 * blocked") or with a browser-binding mismatch at the callback.
 */
@Slf4j
@Component
public class FacebookRedirectUriCheck implements InitializingBean {

    private final FacebookProperties properties;
    private final AppProperties appProperties;

    public FacebookRedirectUriCheck(FacebookProperties properties, AppProperties appProperties) {
        this.properties = properties;
        this.appProperties = appProperties;
    }

    @Override
    public void afterPropertiesSet() {
        if (properties.isConfigured()) {
            log.info("Facebook Login uses Graph API {} and redirect URI {} ({})", properties.apiVersion(),
                    properties.verifyRedirectUri(appProperties.publicBaseUrl()),
                    properties.usesLoginForBusiness() ? "Facebook Login for Business configuration" : "scope list");
        } else {
            properties.verifyRedirectUri(appProperties.publicBaseUrl());
        }
    }
}
