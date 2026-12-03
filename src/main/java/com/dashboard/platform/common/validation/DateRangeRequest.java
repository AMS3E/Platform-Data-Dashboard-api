package com.dashboard.platform.common.validation;

import java.time.LocalDate;

/** Implemented by request records that carry an inclusive date range validated by {@link ValidDateRange}. */
public interface DateRangeRequest {

    LocalDate from();

    LocalDate to();
}
