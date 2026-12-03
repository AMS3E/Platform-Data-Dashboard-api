package com.dashboard.platform.integration.ga4.client;

import com.dashboard.platform.integration.ga4.config.GoogleAnalyticsProperties;
import com.dashboard.platform.integration.ga4.dto.Ga4Dtos;
import com.dashboard.platform.integration.spi.PlatformApiException;
import com.dashboard.platform.integration.spi.PlatformContractException;
import com.dashboard.platform.integration.spi.SecretValue;
import com.dashboard.platform.integration.support.PlatformRestClientFactory;
import com.dashboard.platform.integration.support.google.GoogleApiError;
import com.dashboard.platform.integration.support.google.GoogleApiErrors;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/** Google Analytics Admin API v1beta and Data API v1beta. The OAuth token travels in the Authorization header. */
@Component
public class GoogleAnalyticsApiClient {

    private static final String PLATFORM = "Google Analytics";

    private final RestClient adminApi;
    private final RestClient dataApi;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public GoogleAnalyticsApiClient(PlatformRestClientFactory factory, GoogleAnalyticsProperties properties,
            JsonMapper jsonMapper, Clock clock) {
        this.adminApi = factory.create(properties.adminApiBaseUrl());
        this.dataApi = factory.create(properties.dataApiBaseUrl(), properties.dataApiReadTimeout());
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /** accountSummaries.list: every GA account and property the user can access. */
    public Ga4Dtos.AccountSummaries accountSummaries(String pageToken, SecretValue token) {
        return call(() -> adminApi.get().uri(b -> {
            b.path("/accountSummaries").queryParam("pageSize", 200);
            if (pageToken != null) {
                b.queryParam("pageToken", pageToken);
            }
            return b.build();
        }).header("Authorization", "Bearer " + token.reveal()).retrieve().body(Ga4Dtos.AccountSummaries.class));
    }

    /** properties.get: reporting time zone and currency of one property. */
    public Ga4Dtos.Property property(String propertyId, SecretValue token) {
        return call(() -> adminApi.get().uri("/properties/{id}", propertyId)
                .header("Authorization", "Bearer " + token.reveal()).retrieve().body(Ga4Dtos.Property.class));
    }

    /** properties.runReport (Data API). */
    public Ga4Dtos.RunReportResponse runReport(String propertyId, Ga4Dtos.RunReportRequest request, SecretValue token) {
        return call(() -> dataApi.post().uri("/properties/{id}:runReport", propertyId)
                .header("Authorization", "Bearer " + token.reveal()).contentType(MediaType.APPLICATION_JSON)
                .body(request).retrieve().body(Ga4Dtos.RunReportResponse.class));
    }

    /** properties.batchRunReports (Data API): up to 5 reports of one property in one request. */
    public Ga4Dtos.BatchResponse batchRunReports(String propertyId, Ga4Dtos.BatchRequest request, SecretValue token) {
        return call(() -> dataApi.post().uri("/properties/{id}:batchRunReports", propertyId)
                .header("Authorization", "Bearer " + token.reveal()).contentType(MediaType.APPLICATION_JSON)
                .body(request).retrieve().body(Ga4Dtos.BatchResponse.class));
    }

    /** properties.runRealtimeReport (Data API): the last 30 minutes. */
    public Ga4Dtos.FullReport runRealtimeReport(String propertyId, Ga4Dtos.RealtimeRequest request, SecretValue token) {
        return call(() -> dataApi.post().uri("/properties/{id}:runRealtimeReport", propertyId)
                .header("Authorization", "Bearer " + token.reveal()).contentType(MediaType.APPLICATION_JSON)
                .body(request).retrieve().body(Ga4Dtos.FullReport.class));
    }

    /** properties.getMetadata (Data API): dimensions and metrics of the property, custom definitions included. */
    public Ga4Dtos.MetadataResponse metadata(String propertyId, SecretValue token) {
        return call(() -> dataApi.get().uri("/properties/{id}/metadata", propertyId)
                .header("Authorization", "Bearer " + token.reveal()).retrieve().body(Ga4Dtos.MetadataResponse.class));
    }

    /** properties.dataStreams.list (Admin API): web and app streams of the property. */
    public Ga4Dtos.DataStreams dataStreams(String propertyId, SecretValue token) {
        return call(() -> adminApi.get().uri(b -> b.path("/properties/{id}/dataStreams").queryParam("pageSize", 200)
                        .build(propertyId))
                .header("Authorization", "Bearer " + token.reveal()).retrieve().body(Ga4Dtos.DataStreams.class));
    }

    /** properties.keyEvents.list (Admin API): the events marked as key events. */
    public Ga4Dtos.KeyEvents keyEvents(String propertyId, SecretValue token) {
        return call(() -> adminApi.get().uri(b -> b.path("/properties/{id}/keyEvents").queryParam("pageSize", 200)
                        .build(propertyId))
                .header("Authorization", "Bearer " + token.reveal()).retrieve().body(Ga4Dtos.KeyEvents.class));
    }

    private <T> T call(Supplier<T> request) {
        try {
            T body = request.get();
            if (body == null) {
                throw new PlatformContractException(PLATFORM + " returned an empty response.", null, null);
            }
            return body;
        } catch (PlatformApiException e) {
            throw e;
        } catch (RestClientResponseException e) {
            // A rejected report (incompatible dimensions and metrics, unknown field) says why: keep Google's reason.
            String reason = e.getStatusCode().value() == 400 ? googleMessage(e) : null;
            if (reason != null) {
                throw new PlatformContractException(PLATFORM + " rejected the request: " + reason, "INVALID_ARGUMENT", null);
            }
            throw GoogleApiErrors.map(PLATFORM, e, jsonMapper, clock);
        } catch (RestClientException e) {
            throw GoogleApiErrors.map(PLATFORM, e, jsonMapper, clock);
        }
    }

    /** Google's own explanation of a rejected request (no secrets: it names fields and limits), shortened. */
    private String googleMessage(RestClientResponseException e) {
        try {
            GoogleApiError error = jsonMapper.readValue(e.getResponseBodyAsString(), GoogleApiError.class);
            String message = error == null || error.error() == null ? null : error.error().message();
            if (message == null || message.isBlank()) {
                return null;
            }
            return message.length() > 300 ? message.substring(0, 299) + "…" : message;
        } catch (RuntimeException parse) {
            return null;
        }
    }
}
