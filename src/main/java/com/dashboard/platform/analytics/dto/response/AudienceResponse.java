package com.dashboard.platform.analytics.dto.response;

import com.dashboard.platform.common.domain.PlatformCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Audience breakdowns of one account, as provided by the platform for the exact range.
 *
 * @param available         false when the platform or the account's access cannot provide audience data
 * @param unavailableReason user-facing explanation when {@code available} is false
 */
public record AudienceResponse(UUID accountId, PlatformCode platform, LocalDate from, LocalDate to, boolean available,
        String unavailableReason, List<Breakdown> breakdowns) {

    /** @param unit COUNT or PERCENT */
    public record Breakdown(String key, String title, String metricLabel, String unit, List<Row> rows) {
    }

    public record Row(String key, String label, BigDecimal value) {
    }
}
