package com.dashboard.platform.integration.spi;

import java.util.List;
import java.util.Map;

/**
 * Output of one collection call.
 *
 * @param nextCursor        null when the run is complete; otherwise call again with this cursor
 * @param warnings          user-safe notes (e.g. "metric X unavailable for Pages under 100 likes")
 * @param contentUpdates    metric values for content items that are already stored; their metadata is left untouched
 *                          and values for unknown items are ignored
 * @param stateUpdates      values to remember for this account; they are handed back in later
 *                          {@link CollectionRequest#state()}s once this result's data is stored
 * @param removedContentIds stored content items the platform no longer returns (deleted, or no longer visible with
 *                          the account's access); they are marked removed and leave the lists
 * @param availabilityChecks which reporting days each data category asked for in this call, and whether it failed
 * @param profile           the account's current name, handle and avatar when this call read them (platforms without a
 *                          separate statistics track, whose avatar URLs expire: TikTok), or null to leave them unchanged
 */
public record CollectionResult(List<MetricObservation> observations, List<ContentObservation> content,
        String nextCursor, int apiCalls, int quotaUnits, List<String> warnings, List<ContentMetricsUpdate> contentUpdates,
        Map<String, String> stateUpdates, List<String> removedContentIds, List<AvailabilityCheck> availabilityChecks,
        AccountProfile profile) {

    public CollectionResult {
        observations = observations == null ? List.of() : List.copyOf(observations);
        content = content == null ? List.of() : List.copyOf(content);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        contentUpdates = contentUpdates == null ? List.of() : List.copyOf(contentUpdates);
        stateUpdates = stateUpdates == null ? Map.of() : Map.copyOf(stateUpdates);
        removedContentIds = removedContentIds == null ? List.of() : List.copyOf(removedContentIds);
        availabilityChecks = availabilityChecks == null ? List.of() : List.copyOf(availabilityChecks);
    }

    public CollectionResult(List<MetricObservation> observations, List<ContentObservation> content,
            String nextCursor, int apiCalls, int quotaUnits, List<String> warnings, List<ContentMetricsUpdate> contentUpdates,
            Map<String, String> stateUpdates, List<String> removedContentIds, List<AvailabilityCheck> availabilityChecks) {
        this(observations, content, nextCursor, apiCalls, quotaUnits, warnings, contentUpdates, stateUpdates,
                removedContentIds, availabilityChecks, null);
    }

    public CollectionResult(List<MetricObservation> observations, List<ContentObservation> content,
            String nextCursor, int apiCalls, int quotaUnits, List<String> warnings, List<ContentMetricsUpdate> contentUpdates,
            Map<String, String> stateUpdates, List<String> removedContentIds) {
        this(observations, content, nextCursor, apiCalls, quotaUnits, warnings, contentUpdates, stateUpdates,
                removedContentIds, List.of());
    }

    public CollectionResult(List<MetricObservation> observations, List<ContentObservation> content,
            String nextCursor, int apiCalls, int quotaUnits, List<String> warnings, List<ContentMetricsUpdate> contentUpdates,
            Map<String, String> stateUpdates) {
        this(observations, content, nextCursor, apiCalls, quotaUnits, warnings, contentUpdates, stateUpdates, List.of(),
                List.of());
    }

    public CollectionResult(List<MetricObservation> observations, List<ContentObservation> content,
            String nextCursor, int apiCalls, int quotaUnits, List<String> warnings) {
        this(observations, content, nextCursor, apiCalls, quotaUnits, warnings, List.of(), Map.of());
    }

    /** The same result, carrying the account's current profile. */
    public CollectionResult withProfile(AccountProfile accountProfile) {
        return new CollectionResult(observations, content, nextCursor, apiCalls, quotaUnits, warnings, contentUpdates,
                stateUpdates, removedContentIds, availabilityChecks, accountProfile);
    }

    public boolean complete() {
        return nextCursor == null;
    }

    public static CollectionResult empty() {
        return new CollectionResult(List.of(), List.of(), null, 0, 0, List.of());
    }
}
