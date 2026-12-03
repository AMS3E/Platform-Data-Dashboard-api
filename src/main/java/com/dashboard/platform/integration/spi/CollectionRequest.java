package com.dashboard.platform.integration.spi;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A collection run for one account and an inclusive date range (reporting time zone).
 *
 * @param cursor              resume point from a previous partial run, or null
 * @param pageBudget          maximum number of API pages to fetch in this call before returning a cursor
 * @param state               values the collector stored for this account in earlier runs (see
 *                            {@link CollectionResult#stateUpdates()}), e.g. a platform report job id or a download
 *                            watermark
 * @param collectedContentIds external ids of the content items this run has already stored; a collector that lists
 *                            the same item more than once (several lists, repeated pages) may skip them
 * @param knownContentIds     external ids of the account's stored content items (not removed), sorted; collectors
 *                            that keep their content lists and their content analytics apart read analytics for these
 * @param readContentLists    for {@link PlatformMetricsCollector#collectContentStatistics}: true to read the
 *                            platform's content lists (finds new items), false to refresh the known items only
 */
public record CollectionRequest(AccountContext account, LocalDate from, LocalDate to, String cursor, int pageBudget,
        Map<String, String> state, Set<String> collectedContentIds, List<String> knownContentIds,
        boolean readContentLists) {

    public CollectionRequest {
        state = state == null ? Map.of() : Map.copyOf(state);
        collectedContentIds = collectedContentIds == null ? Set.of() : Set.copyOf(collectedContentIds);
        knownContentIds = knownContentIds == null ? List.of() : List.copyOf(knownContentIds);
    }

    public CollectionRequest(AccountContext account, LocalDate from, LocalDate to, String cursor, int pageBudget,
            Map<String, String> state, Set<String> collectedContentIds) {
        this(account, from, to, cursor, pageBudget, state, collectedContentIds, List.of(), true);
    }

    public CollectionRequest(AccountContext account, LocalDate from, LocalDate to, String cursor, int pageBudget,
            Map<String, String> state) {
        this(account, from, to, cursor, pageBudget, state, Set.of());
    }

    public CollectionRequest(AccountContext account, LocalDate from, LocalDate to, String cursor, int pageBudget) {
        this(account, from, to, cursor, pageBudget, Map.of(), Set.of());
    }
}
