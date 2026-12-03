package com.dashboard.platform.analytics.repository;

import java.math.BigDecimal;

/** One metric's sum over a set of content items (each item's latest value), and how many items had a value. */
public interface ContentMetricSum {

    Integer getMetricDefinitionId();

    BigDecimal getTotal();

    Long getItems();
}
