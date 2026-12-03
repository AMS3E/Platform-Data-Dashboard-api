package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.QualityFlag;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/**
 * One value returned by a platform, already mapped to a catalogue metric code.
 * Dates are in the account's reporting time zone; {@code dimensionKey}/{@code dimensionValue} are "" when the
 * value is not broken down.
 */
public record MetricObservation(String metricCode, PeriodType periodType, LocalDate periodStart,
        LocalDate periodEnd, String dimensionKey, String dimensionValue, BigDecimal value, AccessMode accessBasis,
        Set<QualityFlag> flags) implements Serializable {

    public MetricObservation {
        dimensionKey = dimensionKey == null ? "" : dimensionKey;
        dimensionValue = dimensionValue == null ? "" : dimensionValue;
        flags = flags == null ? Set.of() : Set.copyOf(flags);
    }

    public static MetricObservation daily(String code, LocalDate day, BigDecimal value, AccessMode basis) {
        return new MetricObservation(code, PeriodType.DAY, day, day, "", "", value, basis, Set.of());
    }

    public static MetricObservation snapshot(String code, LocalDate asOf, BigDecimal value, AccessMode basis,
            Set<QualityFlag> flags) {
        return new MetricObservation(code, PeriodType.INSTANT, asOf, asOf, "", "", value, basis, flags);
    }
}
