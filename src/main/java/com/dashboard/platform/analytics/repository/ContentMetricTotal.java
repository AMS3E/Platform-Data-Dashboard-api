package com.dashboard.platform.analytics.repository;

import java.math.BigDecimal;
import java.util.UUID;

/** Sum of one content item's daily values of one metric over a range (projection of a native query). */
public interface ContentMetricTotal {

    UUID getContentItemId();

    Integer getMetricDefinitionId();

    BigDecimal getTotal();

    Boolean getProvisional();
}
