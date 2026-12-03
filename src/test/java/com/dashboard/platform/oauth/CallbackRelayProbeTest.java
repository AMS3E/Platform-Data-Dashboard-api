package com.dashboard.platform.oauth;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.oauth.service.impl.CallbackRelayProbeImpl;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The tunnel check before a sign-in: only this dashboard's relay answer counts as "the tunnel reaches us". */
class CallbackRelayProbeTest {

    static final WireMockServer TUNNEL = new WireMockServer(options().dynamicPort());
    static final URI PUBLIC_BASE = URI.create("http://localhost:3000");
    static final String CALLBACK = "/api/integrations/tiktok/callback";

    @BeforeAll
    static void start() {
        TUNNEL.start();
    }

    @AfterAll
    static void stop() {
        TUNNEL.stop();
    }

    @BeforeEach
    void reset() {
        TUNNEL.resetAll();
    }

    URI redirect() {
        return URI.create(TUNNEL.baseUrl() + CALLBACK);
    }

    @Test
    void theRelaysRedirectToThePublicBaseMeansTheTunnelReachesThisDashboard() {
        TUNNEL.stubFor(get(urlPathEqualTo(CALLBACK)).willReturn(aResponse().withStatus(303)
                .withHeader("Location", "http://localhost:3000" + CALLBACK + "?relay_probe=1")));
        assertThat(new CallbackRelayProbeImpl(true).reachesThisDashboard(redirect(), PUBLIC_BASE)).isTrue();
        // One request, without state, never following the redirect.
        TUNNEL.verify(1, getRequestedFor(urlPathEqualTo(CALLBACK)).withQueryParam("relay_probe", equalTo("1")));
    }

    @Test
    void aTunnelProvidersErrorPageOrAnotherRedirectDoesNotCount() {
        // ngrok's "endpoint offline" page, Cloudflare's 530 and a redirect somewhere else.
        TUNNEL.stubFor(get(urlPathEqualTo(CALLBACK)).willReturn(aResponse().withStatus(404).withBody("ERR_NGROK_3200")));
        assertThat(new CallbackRelayProbeImpl(true).reachesThisDashboard(redirect(), PUBLIC_BASE)).isFalse();
        TUNNEL.stubFor(get(urlPathEqualTo(CALLBACK)).willReturn(aResponse().withStatus(530)));
        assertThat(new CallbackRelayProbeImpl(true).reachesThisDashboard(redirect(), PUBLIC_BASE)).isFalse();
        TUNNEL.stubFor(get(urlPathEqualTo(CALLBACK)).willReturn(aResponse().withStatus(303)
                .withHeader("Location", "https://elsewhere.example/" + CALLBACK)));
        assertThat(new CallbackRelayProbeImpl(true).reachesThisDashboard(redirect(), PUBLIC_BASE)).isFalse();
    }

    @Test
    void anAddressThatNoLongerExistsIsNotReachable() {
        URI gone = URI.create("https://tunnel-that-was-stopped.invalid" + CALLBACK);
        assertThat(new CallbackRelayProbeImpl(true).reachesThisDashboard(gone, PUBLIC_BASE)).isFalse();
    }

    @Test
    void switchedOffItAlwaysPasses() {
        URI gone = URI.create("https://tunnel-that-was-stopped.invalid" + CALLBACK);
        assertThat(new CallbackRelayProbeImpl(false).reachesThisDashboard(gone, PUBLIC_BASE)).isTrue();
    }
}
