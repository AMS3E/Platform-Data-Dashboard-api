package com.dashboard.platform.integration.spi;

import java.time.LocalDate;

/**
 * Whether a catalogue metric is available for an account right now, and why not.
 *
 * @param status     what the platform can provide for this account
 * @param reason     user-safe explanation when the metric is not (yet) available
 * @param expectedBy for {@link Status#AWAITING_FIRST_REPORT}: the day the platform's first report is expected, when known
 * @param expectedAt the same as a moment, when the platform documents it (YouTube Reporting API: within 48 hours of
 *                   the report job), or null
 */
public record MetricCapability(String metricCode, Status status, String reason, LocalDate expectedBy,
        java.time.Instant expectedAt) {

    public enum Status {
        /** The platform provides the metric for this account. */
        AVAILABLE,
        /** Provided, but delivered as delayed report files and the first one has not arrived yet. */
        AWAITING_FIRST_REPORT,
        /** The account's authorization does not cover it (public tracking, a permission not granted). */
        PERMISSION_REQUIRED,
        /** The platform does not provide it for this kind of account. */
        UNSUPPORTED
    }

    public MetricCapability {
        status = status == null ? Status.AVAILABLE : status;
    }

    public MetricCapability(String metricCode, Status status, String reason, LocalDate expectedBy) {
        this(metricCode, status, reason, expectedBy, null);
    }

    /** Available, or missing for lack of permission (the common case). */
    public MetricCapability(String metricCode, boolean available, String reason) {
        this(metricCode, available ? Status.AVAILABLE : Status.PERMISSION_REQUIRED, available ? null : reason, null);
    }

    public static MetricCapability awaitingFirstReport(String metricCode, String reason, LocalDate expectedBy) {
        return new MetricCapability(metricCode, Status.AWAITING_FIRST_REPORT, reason, expectedBy);
    }

    public static MetricCapability awaitingFirstReport(String metricCode, String reason, LocalDate expectedBy,
            java.time.Instant expectedAt) {
        return new MetricCapability(metricCode, Status.AWAITING_FIRST_REPORT, reason, expectedBy, expectedAt);
    }

    public static MetricCapability permissionRequired(String metricCode, String reason) {
        return new MetricCapability(metricCode, Status.PERMISSION_REQUIRED, reason, null);
    }

    public static MetricCapability unsupported(String metricCode, String reason) {
        return new MetricCapability(metricCode, Status.UNSUPPORTED, reason, null);
    }

    /** Whether the account can provide the metric (now or once the first report arrives). */
    public boolean available() {
        return status == Status.AVAILABLE || status == Status.AWAITING_FIRST_REPORT;
    }
}
