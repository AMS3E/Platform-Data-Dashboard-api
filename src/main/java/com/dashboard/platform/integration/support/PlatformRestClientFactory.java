package com.dashboard.platform.integration.support;

import java.net.http.HttpClient;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Builds {@link RestClient}s for platform APIs with fixed timeouts and call recording.
 * Request/response bodies are never logged.
 */
@Slf4j
@Component
public class PlatformRestClientFactory {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

    private final RestClient.Builder builder;
    private final HttpClient httpClient;

    public PlatformRestClientFactory(RestClient.Builder builder) {
        this.builder = builder;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public RestClient create(String baseUrl) {
        return create(baseUrl, READ_TIMEOUT);
    }

    /** For APIs whose calls legitimately run longer than the default read timeout (e.g. GA4 Data API reports). */
    public RestClient create(String baseUrl, Duration readTimeout) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    long start = System.nanoTime();
                    int status = 0;
                    try {
                        ClientHttpResponse response = execution.execute(request, body);
                        status = response.getStatusCode().value();
                        return response;
                    } finally {
                        long ms = (System.nanoTime() - start) / 1_000_000;
                        String path = request.getURI().getRawPath();
                        ApiCallRecorder.record(request.getMethod().name(), path, status, ms);
                        log.debug("Platform call {} {} -> {} ({} ms)", request.getMethod(), path, status, ms);
                    }
                })
                .build();
    }
}
