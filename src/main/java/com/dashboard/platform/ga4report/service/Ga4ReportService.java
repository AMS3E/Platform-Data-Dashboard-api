package com.dashboard.platform.ga4report.service;

import com.dashboard.platform.ga4report.dto.request.Ga4ReportBatchRequest;
import com.dashboard.platform.ga4report.dto.response.Ga4CatalogResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4RealtimeResponse;
import com.dashboard.platform.ga4report.dto.response.Ga4ReportBatchResponse;
import java.util.UUID;

/**
 * Live Google Analytics 4 reports of one property the caller owns, queried from the Data API and Admin API and
 * cached, within the property's quotas. Nothing here is stored in the database.
 */
public interface Ga4ReportService {

    /** The property's settings, streams, key events, dimensions and metrics, and which reports have data. */
    Ga4CatalogResponse catalog(UUID ownerUserId, UUID accountId);

    /** Up to five reports, each with an optional comparison range. */
    Ga4ReportBatchResponse reports(UUID ownerUserId, UUID accountId, Ga4ReportBatchRequest request);

    /** The last 30 minutes. */
    /**
     * The last 30 minutes; {@code breakdown} (country by default, city, deviceCategory, platform, streamName or
     * appVersion) is the "active users by" card, {@code userProperty} (a customUser:… dimension, optional) adds that
     * breakdown.
     */
    Ga4RealtimeResponse realtime(UUID ownerUserId, UUID accountId, String breakdown, String userProperty);
}
