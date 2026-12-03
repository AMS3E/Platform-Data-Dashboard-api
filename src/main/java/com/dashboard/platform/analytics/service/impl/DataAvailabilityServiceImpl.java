package com.dashboard.platform.analytics.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.dto.DataAvailabilityState;
import com.dashboard.platform.analytics.dto.response.DataCategoryAvailabilityResponse;
import com.dashboard.platform.analytics.repository.AccountDataAvailabilityRepository;
import com.dashboard.platform.analytics.repository.AccountDataAvailabilityRepository.FirstArrival;
import com.dashboard.platform.analytics.repository.AccountDataAvailabilityRepository.Row;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AvailabilityCheck;
import com.dashboard.platform.integration.spi.DataCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DataAvailabilityServiceImpl implements DataAvailabilityService {

    /** Days the delay must have been measured on before the dashboard relies on it. */
    static final int MINIMUM_LAG_SAMPLES = 3;
    /** The delay is the median over at most this many of the most recent measured days. */
    static final int LAG_SAMPLES = 14;
    /** Days older than this are not looked at for the delay. */
    static final int LAG_WINDOW_DAYS = 120;
    /** A day that arrived later than this after it ended was read as history, not as a newly published day. */
    static final Duration MAXIMUM_LAG = Duration.ofDays(14);
    /** Two runs whose first-collection times differ by less than this count as the same run. */
    static final Duration SAME_RUN = Duration.ofMinutes(1);

    private final AccountDataAvailabilityRepository repository;
    private final PlatformIntegrationRegistry registry;
    private final Clock clock;

    @Override
    @Transactional
    public void recordChecks(PlatformAccount account, UUID syncJobId, List<AvailabilityCheck> checks) {
        if (checks == null || checks.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        // One row per category: the call's whole range, and its error if any request failed.
        Map<String, AvailabilityCheck> merged = new LinkedHashMap<>();
        for (AvailabilityCheck check : checks) {
            merged.merge(check.category(), check, (a, b) -> new AvailabilityCheck(a.category(), earlier(a.from(), b.from()),
                    later(a.to(), b.to()), b.error() != null ? b.error() : a.error()));
        }
        Map<String, DataCategory> categories = new LinkedHashMap<>();
        categories(account).forEach(c -> categories.put(c.key(), c));
        for (AvailabilityCheck check : merged.values()) {
            DataCategory category = categories.get(check.category());
            if (category == null) {
                continue; // a category the platform no longer declares
            }
            repository.recordCheck(account.getId(), category.key(), check.from(), check.to(), syncJobId, now,
                    check.error());
            refreshDerived(account, category);
        }
    }

    /** Stored range and observed delay of a category, from the stored values. */
    private void refreshDerived(PlatformAccount account, DataCategory category) {
        LocalDate[] span = repository.storedDays(account.getId(), category.metricCodes(), category.contentLevel());
        LocalDate since = LocalDate.now(clock.withZone(account.zoneId())).minusDays(LAG_WINDOW_DAYS);
        List<FirstArrival> arrivals = repository.firstArrivals(account.getId(), category.metricCodes(),
                category.contentLevel(), since);
        Lag lag = observedLag(arrivals, account.zoneId());
        repository.updateDerived(account.getId(), category.key(), span[0], span[1],
                lag.samples() >= MINIMUM_LAG_SAMPLES ? (int) lag.median().toMinutes() : null, lag.samples());
    }

    /** The median delay over the most recent days and the number of days it was measured on. */
    record Lag(Duration median, int samples) {
    }

    /**
     * Measures how late days arrived: a day counts when the day before it is stored too and arrived in an earlier run
     * (a day read together with older ones, by a history import or after a pause, says nothing about when it was
     * published). Its delay is the time between the end of the day in the platform's zone and its first arrival.
     */
    static Lag observedLag(List<FirstArrival> arrivals, ZoneId zone) {
        List<Duration> samples = new ArrayList<>();
        for (int i = 1; i < arrivals.size(); i++) {
            FirstArrival previous = arrivals.get(i - 1);
            FirstArrival day = arrivals.get(i);
            if (day.firstCollectedAt() == null || previous.firstCollectedAt() == null
                    || !day.day().equals(previous.day().plusDays(1))
                    || !day.firstCollectedAt().isAfter(previous.firstCollectedAt().plus(SAME_RUN))) {
                continue;
            }
            Duration lag = Duration.between(day.day().plusDays(1).atStartOfDay(zone).toInstant(), day.firstCollectedAt());
            if (!lag.isNegative() && lag.compareTo(MAXIMUM_LAG) <= 0) {
                samples.add(lag);
            }
        }
        if (samples.isEmpty()) {
            return new Lag(null, 0);
        }
        List<Duration> recent = new ArrayList<>(samples.subList(Math.max(0, samples.size() - LAG_SAMPLES), samples.size()));
        recent.sort(null);
        int n = recent.size();
        Duration median = n % 2 == 1 ? recent.get(n / 2) : recent.get(n / 2 - 1).plus(recent.get(n / 2)).dividedBy(2);
        return new Lag(median, n);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DataCategoryAvailabilityResponse> availability(PlatformAccount account) {
        Map<String, Row> rows = repository.findAll(account.getId());
        Instant now = clock.instant();
        ZoneId zone = account.zoneId();
        LocalDate lastPossible = registry.dataPolicy(account.getPlatform()).lastRequestDay(zone, now);
        List<DataCategory> categories = categories(account);
        List<DataCategoryAvailabilityResponse> result = new ArrayList<>();
        for (int i = 0; i < categories.size(); i++) {
            DataCategory category = categories.get(i);
            // A failed analytics read is reported by the account; it concerns the first category's request.
            String inherited = i == 0 ? account.getAnalyticsError() : null;
            result.add(evaluate(category, rows.get(category.key()), inherited, now, zone, lastPossible));
        }
        return result;
    }

    /**
     * The category's state. Pending days run from the day after the newest stored one to the last day runs ask for
     * (today where the platform's ranges end today). CURRENT: no pending day is due yet, which means only the
     * current day is missing, or by the delay measured for the account the platform would not have released the next
     * day yet. WAITING: a complete day is missing while the delay is still being learned, or it is due but within the
     * tolerance. DELAYED: later than the measured delay plus its tolerance.
     */
    static DataCategoryAvailabilityResponse evaluate(DataCategory category, Row row, String inheritedError, Instant now,
            ZoneId zone, LocalDate lastPossible) {
        if (row == null) {
            return new DataCategoryAvailabilityResponse(category.key(), category.label(), DataAvailabilityState.NOT_CHECKED,
                    null, null, null, null, null, null, null, null, null, inheritedError, null, 0, MINIMUM_LAG_SAMPLES);
        }
        LocalDate latest = row.latestAvailableDate();
        LocalDate pendingFrom = latest != null && latest.isBefore(lastPossible) ? latest.plusDays(1) : null;
        LocalDate pendingTo = pendingFrom == null ? null : lastPossible;
        Duration lag = row.typicalLagMinutes() == null ? null : Duration.ofMinutes(row.typicalLagMinutes());
        LocalDate expected = lag == null ? null : DataAvailabilityService.expectedDay(now, lag, zone);
        // The newest day that should be stored by now: the last complete day, or the one the measured delay allows.
        LocalDate lastComplete = now.atZone(zone).toLocalDate().minusDays(1);
        LocalDate due = expected == null || expected.isAfter(lastComplete) ? lastComplete : expected;
        String error = row.lastError() != null ? row.lastError() : inheritedError;
        DataAvailabilityState state;
        if (error != null) {
            state = DataAvailabilityState.FAILED;
        } else if (latest == null) {
            state = DataAvailabilityState.NO_DATA;
        } else if (pendingFrom == null || !latest.isBefore(due)) {
            state = DataAvailabilityState.CURRENT;
        } else if (lag == null
                || !latest.isBefore(DataAvailabilityService.expectedDay(now, lag.plus(tolerance(lag)), zone))) {
            state = DataAvailabilityState.WAITING;
        } else {
            state = DataAvailabilityState.DELAYED;
        }
        return new DataCategoryAvailabilityResponse(category.key(), category.label(), state, row.earliestAvailableDate(),
                latest, pendingFrom, pendingTo, expected, row.lastRequestedFrom(), row.lastRequestedTo(),
                row.lastCheckedAt(), row.lastSuccessAt(), error,
                lag == null ? null : Math.round(lag.toMinutes() / 6.0) / 10.0, row.lagSamples(), MINIMUM_LAG_SAMPLES);
    }

    /** How much later than usual a day may arrive before it counts as delayed: half the usual delay, at least 12 hours. */
    static Duration tolerance(Duration lag) {
        Duration half = lag.dividedBy(2);
        return half.compareTo(Duration.ofHours(12)) < 0 ? Duration.ofHours(12) : half;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Duration> typicalLag(PlatformAccount account) {
        List<DataCategory> categories = categories(account);
        Row row = repository.findAll(account.getId()).get(categories.getFirst().key());
        return row == null || row.typicalLagMinutes() == null ? Optional.empty()
                : Optional.of(Duration.ofMinutes(row.typicalLagMinutes()));
    }

    private List<DataCategory> categories(PlatformAccount account) {
        if (!registry.isImplemented(account.getPlatform())) {
            return List.of(DataCategory.DAILY);
        }
        List<DataCategory> declared = registry.collector(account.getPlatform()).dataCategories();
        return declared.isEmpty() ? List.of(DataCategory.DAILY) : declared;
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isBefore(a) ? a : b;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isAfter(a) ? a : b;
    }
}
