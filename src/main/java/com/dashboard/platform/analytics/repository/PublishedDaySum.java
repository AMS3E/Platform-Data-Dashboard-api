package com.dashboard.platform.analytics.repository;

import java.math.BigDecimal;

/**
 * One metric's sum over the items published on one day (YYYY-MM-DD in the account's time zone): each item's latest
 * value, and how many items had one.
 */
public interface PublishedDaySum {

    String getDay();

    Integer getMetricDefinitionId();

    BigDecimal getTotal();

    Long getItems();
}
