package com.dashboard.platform.integration.spi;

import java.util.List;
import java.util.Map;

/**
 * Current statistics of one account (counts such as subscribers, lifetime views and videos, as snapshot
 * observations) with its current name and avatar, read without the platform's analytics API.
 *
 * @param stateUpdates values to remember for this account (for example the channel's creation day), handed back in
 *                     later {@link CollectionRequest#state()}s
 */
public record StatisticsResult(List<MetricObservation> observations, AccountProfile profile, int apiCalls,
        int quotaUnits, List<String> warnings, Map<String, String> stateUpdates) {

    public StatisticsResult {
        observations = observations == null ? List.of() : List.copyOf(observations);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        stateUpdates = stateUpdates == null ? Map.of() : Map.copyOf(stateUpdates);
    }

    /** The same values as a collection result, for storing them like any other run. */
    public CollectionResult asCollectionResult() {
        return new CollectionResult(observations, List.of(), null, apiCalls, quotaUnits, warnings, List.of(),
                stateUpdates);
    }
}
