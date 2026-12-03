package com.dashboard.platform.analytics.dto.request;

import com.dashboard.platform.analytics.dto.ContentSort;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.validation.DateRangeRequest;
import com.dashboard.platform.common.validation.ValidDateRange;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

@ValidDateRange
public record ContentQueryRequest(
        @NotNull LocalDate from,
        @NotNull LocalDate to,
        ContentType contentType,
        Set<PlatformCode> platform,
        @Size(max = 50) Set<UUID> accountIds,
        @Size(max = 100) String q,
        ContentSort sort,
        // Platforms that report current totals only (TikTok) read their content up to this day when it is later than
        // `to`: their newest saved values, while the dashboard-wide range ends on the newest day every platform has
        // completed (decision #93). Other platforms always read up to `to`.
        LocalDate snapshotThrough,
        // Only content published from this moment (inclusive) and before publishedBefore (exclusive): the dashboard
        // sends the range's first and last day in the platform's time zone, so a period lists its own videos.
        Instant publishedFrom,
        Instant publishedBefore) implements DateRangeRequest {

    /** Whether the content is limited to a publication window (either end may be open). */
    public boolean filtersPublished() {
        return publishedFrom != null || publishedBefore != null;
    }

    /** The window's start; the earliest moment when it is open. */
    public Instant publishedFromOrMin() {
        return publishedFrom != null ? publishedFrom : Instant.parse("1970-01-01T00:00:00Z");
    }

    /** The window's end (exclusive); a far future moment when it is open. */
    public Instant publishedBeforeOrMax() {
        return publishedBefore != null ? publishedBefore : Instant.parse("9999-01-01T00:00:00Z");
    }
}
