package com.dashboard.platform.integration.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformUnavailableException;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Read timeouts per client, and how a slow answer is told apart from an unreachable host. */
class PlatformRestClientFactoryTest {

    static final WireMockServer WIREMOCK = new WireMockServer(options().dynamicPort());
    final PlatformRestClientFactory factory = new PlatformRestClientFactory(RestClient.builder());

    @BeforeAll
    static void start() {
        WIREMOCK.start();
        WIREMOCK.stubFor(get(urlPathEqualTo("/slow")).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/plain").withBody("ok").withFixedDelay(1_500)));
    }

    @AfterAll
    static void stop() {
        WIREMOCK.stop();
    }

    @Test
    void aSlowAnswerWithinTheClientsReadTimeoutSucceeds() {
        RestClient client = factory.create(WIREMOCK.baseUrl(), Duration.ofSeconds(10));
        assertThat(client.get().uri("/slow").retrieve().body(String.class)).isEqualTo("ok");
    }

    @Test
    void anAnswerSlowerThanTheReadTimeoutIsReportedAsTimeout() {
        RestClient client = factory.create(WIREMOCK.baseUrl(), Duration.ofMillis(300));
        RestClientException ex = catchThrowableOfType(RestClientException.class,
                () -> client.get().uri("/slow").retrieve().body(String.class));
        PlatformApiException mapped = PlatformHttpErrors.map("Google Analytics", ex);
        assertThat(mapped).isInstanceOf(PlatformUnavailableException.class);
        assertThat(mapped.isRetryable()).isTrue();
        assertThat(mapped.getMessage()).isEqualTo("Google Analytics did not answer in time.");
        assertThat(mapped.getPlatformErrorCode()).isEqualTo("TIMEOUT");
    }

    @Test
    void aRefusedConnectionIsStillReportedAsUnreachable() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        RestClient client = factory.create("http://127.0.0.1:" + closedPort, Duration.ofSeconds(5));
        RestClientException ex = catchThrowableOfType(RestClientException.class,
                () -> client.get().uri("/x").retrieve().body(String.class));
        assertThat(PlatformHttpErrors.map("Google Analytics", ex).getMessage())
                .isEqualTo("Google Analytics could not be reached.");
    }
}
