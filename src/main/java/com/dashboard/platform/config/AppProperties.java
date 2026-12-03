package com.dashboard.platform.config;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application-wide settings.
 *
 * @param publicBaseUrl  public origin of the dashboard (reverse proxy / Next.js); used for OAuth redirect URIs
 * @param apiDocsPublic  whether Swagger UI and the OpenAPI document are reachable without authentication
 * @param cors           allowed origins when the frontend is served from a different origin than the API
 */
@Validated
@ConfigurationProperties(prefix = "pdd")
public record AppProperties(URI publicBaseUrl, boolean apiDocsPublic, Cors cors) {

    public AppProperties {
        if (publicBaseUrl == null) {
            publicBaseUrl = URI.create("http://localhost:3000");
        }
        if (cors == null) {
            cors = new Cors(List.of());
        }
    }

    /** Origin (scheme://host[:port]) of {@link #publicBaseUrl()}, used for Origin header checks. */
    public String publicOrigin() {
        URI uri = publicBaseUrl;
        return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
    }

    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null ? List.of()
                    : allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }
}
