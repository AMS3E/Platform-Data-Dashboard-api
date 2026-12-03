package com.dashboard.platform.integration.facebook;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.integration.facebook.config.FacebookProperties;
import com.dashboard.platform.integration.facebook.service.impl.FacebookIntegrationServiceImpl;
import com.dashboard.platform.integration.spi.AuthorizationRequest;
import java.net.URI;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

/** The Facebook login dialog URL for classic Facebook Login (scope) and Facebook Login for Business (config_id). */
class FacebookAuthorizationUrlTest {

    static final AuthorizationRequest REQUEST = new AuthorizationRequest(
            URI.create("http://localhost:3000/api/integrations/facebook/callback"), "state-123", null,
            Set.of("pages_show_list", "pages_read_engagement", "read_insights"), false);

    static MultiValueMap<String, String> params(String loginConfigId) {
        FacebookProperties properties = new FacebookProperties("app-id", "app-secret", null, null, null, 0, loginConfigId,
                null);
        URI url = new FacebookIntegrationServiceImpl(properties, null, null, Clock.systemUTC()).authorizationUrl(REQUEST);
        assertThat(url.getPath()).isEqualTo("/v27.0/dialog/oauth");
        return UriComponentsBuilder.fromUri(url).build().getQueryParams();
    }

    @Test
    void classicFacebookLoginRequestsScopes() {
        MultiValueMap<String, String> params = params(null);
        assertThat(params.getFirst("scope")).contains("read_insights", "pages_show_list", "pages_read_engagement");
        assertThat(params).doesNotContainKey("config_id");
        assertThat(params.getFirst("response_type")).isEqualTo("code");
        assertThat(params.getFirst("state")).isEqualTo("state-123");
    }

    @Test
    void facebookLoginForBusinessSendsTheConfigurationInsteadOfScopes() {
        MultiValueMap<String, String> params = params("987654321012345");
        assertThat(params.getFirst("config_id")).isEqualTo("987654321012345");
        assertThat(params).doesNotContainKey("scope");
        assertThat(params.getFirst("response_type")).isEqualTo("code");
    }
}
