package com.dashboard.platform.common.domain;

/** Why a value is partial, approximate or missing. Stored on metric rows and returned by the API. */
public enum QualityFlag {
    PROVISIONAL,
    THRESHOLDED,
    SAMPLED,
    ROUNDED,
    OTHER_ROW,
    PARTIAL_DATA,
    PARTIAL_PERIOD,
    NO_SNAPSHOT,
    NOT_AVAILABLE_FOR_RANGE,
    PREVIOUS_PERIOD_BEFORE_HISTORY,
    DERIVED_VALUE_SUPPRESSED
}
