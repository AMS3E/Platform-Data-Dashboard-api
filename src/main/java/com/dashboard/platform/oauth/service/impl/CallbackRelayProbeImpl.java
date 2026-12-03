package com.dashboard.platform.oauth.service.impl;

import com.dashboard.platform.oauth.service.CallbackRelayProbe;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Sends one GET to the redirect URI with a {@code relay_probe} parameter and no {@code state}. The relay answers any
 * callback that arrives on the tunnel host with a 303 to PUBLIC_BASE_URL and does not process it, so the probe creates
 * no state and no audit entry. Redirects are not followed, so the probe never reaches PUBLIC_BASE_URL itself.
 */
@Slf4j
@Service
public class CallbackRelayProbeImpl implements CallbackRelayProbe {

    private static final Duration TIMEOUT = Duration.ofSeconds(6);

    private final boolean enabled;
    private final HttpClient http;

    public CallbackRelayProbeImpl(@Value("${pdd.oauth.relay-probe:true}") boolean enabled) {
        this.enabled = enabled;
        this.http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public boolean reachesThisDashboard(URI redirectUri, URI publicBaseUrl) {
        if (!enabled) {
            return true;
        }
        URI probe = UriComponentsBuilder.fromUri(redirectUri).replaceQuery("relay_probe=1").build(true).toUri();
        HttpRequest request = HttpRequest.newBuilder(probe).timeout(TIMEOUT).GET()
                // ngrok's free plan shows a warning page to browsers; this header skips it for API-style clients.
                .header("ngrok-skip-browser-warning", "1")
                .build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            String location = response.headers().firstValue("Location").orElse("");
            String expected = UriComponentsBuilder.fromUri(publicBaseUrl).replacePath(redirectUri.getPath())
                    .replaceQuery(null).build().toUriString();
            boolean reached = response.statusCode() == 303 && location.startsWith(expected);
            if (!reached) {
                log.warn("Redirect URI host {} answered {} instead of this dashboard's relay; the tunnel is not "
                        + "forwarding to this dashboard", redirectUri.getHost(), response.statusCode());
            }
            return reached;
        } catch (IOException e) {
            log.warn("Redirect URI host {} is not reachable ({}); the tunnel is not running", redirectUri.getHost(),
                    e.getClass().getSimpleName());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
