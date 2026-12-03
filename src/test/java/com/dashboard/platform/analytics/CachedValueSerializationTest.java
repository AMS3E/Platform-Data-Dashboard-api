package com.dashboard.platform.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.integration.spi.AudienceReport;
import com.dashboard.platform.integration.spi.MetricObservation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.RedisSerializer;

/** Values cached by the live query components must survive the Redis cache's default (JDK) value serializer. */
class CachedValueSerializationTest {

    final RedisSerializer<Object> serializer = RedisSerializer.java(getClass().getClassLoader());

    @Test
    void rangeTotalRoundTrips() {
        MetricObservation value = new MetricObservation("ga4.active_users", PeriodType.MONTH, LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 31), "", "", new BigDecimal("777"), AccessMode.AUTHORIZED,
                Set.of(QualityFlag.THRESHOLDED));
        assertThat(serializer.deserialize(serializer.serialize(value))).isEqualTo(value);
    }

    @Test
    void audienceReportRoundTrips() {
        AudienceReport value = new AudienceReport(List.of(new AudienceReport.Breakdown("country", "Countries", "Views",
                "COUNT", List.of(new AudienceReport.Row("US", "United States", new BigDecimal("300"))))));
        assertThat(serializer.deserialize(serializer.serialize(value))).isEqualTo(value);
    }
}
