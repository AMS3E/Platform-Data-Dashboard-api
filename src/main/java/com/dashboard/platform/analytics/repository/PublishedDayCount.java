package com.dashboard.platform.analytics.repository;

/** How many content items were published on one day (YYYY-MM-DD in the account's time zone). */
public interface PublishedDayCount {

    String getDay();

    Long getItems();
}
