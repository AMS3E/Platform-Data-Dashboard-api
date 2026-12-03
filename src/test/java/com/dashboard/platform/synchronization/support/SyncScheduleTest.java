package com.dashboard.platform.synchronization.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.service.DataAvailabilityService;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.PlatformDataPolicy;
import com.dashboard.platform.integration.spi.PlatformMetricsCollector;
import com.dashboard.platform.synchronization.repository.AccountSyncStateRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * How often a YouTube channel's full sync runs while its first impressions file is due (decision #65). The real case:
 * the report job was created Nov 16, 2026, 08:38 UTC, so the first file is due by Nov 18, 08:38 UTC (3:38 PM Phnom Penh).
 */
class SyncScheduleTest {

    private static final Instant DUE = Instant.parse("2026-11-18T08:38:35Z");

    private SyncSchedule schedule(Instant now, Optional<Instant> firstReportDue, LocalDate dataThrough) {
        PlatformIntegrationRegistry registry = mock(PlatformIntegrationRegistry.class);
        PlatformMetricsCollector collector = mock(PlatformMetricsCollector.class);
        when(registry.isImplemented(PlatformCode.YOUTUBE)).thenReturn(true);
        when(registry.collector(PlatformCode.YOUTUBE)).thenReturn(collector);
        when(collector.supportsStatisticsSync()).thenReturn(true);
        when(collector.firstReportExpectedAt(anyMap())).thenReturn(firstReportDue);
        PlatformDataPolicy policy = mock(PlatformDataPolicy.class);
        when(policy.collectsToday()).thenReturn(false);
        when(policy.lastRequestDay(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenCallRealMethod();
        when(registry.dataPolicy(PlatformCode.YOUTUBE)).thenReturn(policy);
        DataAvailabilityService availability = mock(DataAvailabilityService.class);
        when(availability.typicalLag(org.mockito.ArgumentMatchers.any())).thenReturn(Optional.of(Duration.ofHours(60)));
        AccountSyncStateRepository state = mock(AccountSyncStateRepository.class);
        when(state.findAll(org.mockito.ArgumentMatchers.any())).thenReturn(Map.of());
        SyncProperties properties = new SyncProperties(true, "w", null, null, 4, null, 0, null, null, null, null, 0, 0, 0,
                null, null, null, null, null, 0, 0, null, null, null, null, null, 0);
        return new SyncSchedule(registry, availability, properties, state, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static PlatformAccount account(LocalDate dataThrough) {
        PlatformAccount account = mock(PlatformAccount.class);
        when(account.getId()).thenReturn(UUID.randomUUID());
        when(account.getPlatform()).thenReturn(PlatformCode.YOUTUBE);
        when(account.getAccessMode()).thenReturn(AccessMode.AUTHORIZED);
        when(account.getDataAvailableThrough()).thenReturn(dataThrough);
        when(account.zoneId()).thenReturn(ZoneId.of("America/Los_Angeles"));
        return account;
    }

    @Test
    void everyFifteenMinutesFromADayBeforeToADayAfterTheFirstFileIsDue() {
        LocalDate through = LocalDate.parse("2026-11-14");
        // Nov 17, 09:40 UTC (4:40 PM Phnom Penh): within a day of the due moment.
        assertThat(schedule(Instant.parse("2026-11-17T09:40:00Z"), Optional.of(DUE), through)
                .fullSyncInterval(account(through))).isEqualTo(Duration.ofMinutes(15));
        assertThat(schedule(DUE.plus(Duration.ofHours(23)), Optional.of(DUE), through)
                .fullSyncInterval(account(through))).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void backToTheUsualScheduleOutsideTheWindowOrOnceTheFileWasRead() {
        LocalDate through = LocalDate.parse("2026-11-14");
        // Two days before it is due: the usual check (hourly while a day is pending, or every 6 hours).
        assertThat(schedule(DUE.minus(Duration.ofHours(30)), Optional.of(DUE), through).fullSyncInterval(account(through)))
                .isGreaterThanOrEqualTo(Duration.ofHours(1));
        assertThat(schedule(DUE.plus(Duration.ofHours(25)), Optional.of(DUE), through).fullSyncInterval(account(through)))
                .isGreaterThanOrEqualTo(Duration.ofHours(1));
        // The first file was read: nothing awaited.
        assertThat(schedule(Instant.parse("2026-11-17T09:40:00Z"), Optional.empty(), through).fullSyncInterval(account(through)))
                .isGreaterThanOrEqualTo(Duration.ofHours(1));
    }

    /**
     * TikTok (no history, totals read by the full sync): the real case of 2026-12-01. The job queued Nov 30, 10:02 UTC
     * read the totals, the machine was then off overnight, and the job finished its video list on Dec 1, 01:19 UTC. The
     * next sync is due at once instead of an hour later, so Dec 1 gets its followers and likes.
     */
    @Test
    void aPlatformWithoutHistorySyncsAtOnceWhenTodayHasNoSavedTotals() {
        Instant now = Instant.parse("2026-12-01T01:20:00Z");
        Instant finished = Instant.parse("2026-12-01T01:19:17Z");
        PlatformIntegrationRegistry registry = mock(PlatformIntegrationRegistry.class);
        PlatformMetricsCollector collector = mock(PlatformMetricsCollector.class);
        PlatformDataPolicy policy = mock(PlatformDataPolicy.class);
        when(registry.isImplemented(PlatformCode.TIKTOK)).thenReturn(true);
        when(registry.collector(PlatformCode.TIKTOK)).thenReturn(collector);
        when(registry.dataPolicy(PlatformCode.TIKTOK)).thenReturn(policy);
        when(policy.maxHistory()).thenReturn(Duration.ofDays(1));
        SyncProperties properties = new SyncProperties(true, "w", null, null, 4, null, 0, null, null, null, null, 0, 0, 0,
                null, null, null, null, null, 0, 0, null, null, null, null, null, 0);
        SyncSchedule schedule = new SyncSchedule(registry, mock(DataAvailabilityService.class), properties,
                mock(AccountSyncStateRepository.class), Clock.fixed(now, ZoneOffset.UTC));
        PlatformAccount account = mock(PlatformAccount.class);
        when(account.getPlatform()).thenReturn(PlatformCode.TIKTOK);
        when(account.zoneId()).thenReturn(ZoneId.of("UTC"));
        when(account.getLastSyncAt()).thenReturn(finished);
        when(account.getLastSuccessfulSyncAt()).thenReturn(finished);
        when(account.getStatisticsSyncedAt()).thenReturn(Instant.parse("2026-11-30T10:02:53Z"));

        assertThat(schedule.fullSyncDue(account, now)).isTrue();
        // The planner takes "now" once before its loop, so it is a moment earlier than the clock when checked.
        assertThat(schedule.fullSyncDue(account, now.minusMillis(5))).isTrue();
        assertThat(schedule.nextFullSync(account)).isEqualTo(now);

        // Totals read today: the usual hourly schedule.
        when(account.getStatisticsSyncedAt()).thenReturn(Instant.parse("2026-12-01T00:30:00Z"));
        assertThat(schedule.fullSyncDue(account, now)).isFalse();
        assertThat(schedule.nextFullSync(account)).isEqualTo(finished.plus(Duration.ofHours(1)));

        // The last sync failed: the usual schedule, never a retry every few minutes.
        when(account.getStatisticsSyncedAt()).thenReturn(Instant.parse("2026-11-30T10:02:53Z"));
        when(account.getLastSuccessfulSyncAt()).thenReturn(Instant.parse("2026-11-30T23:00:00Z"));
        assertThat(schedule.fullSyncDue(account, now)).isFalse();

        // Platforms with history (Facebook) fill a missed day later: the usual schedule.
        when(account.getLastSuccessfulSyncAt()).thenReturn(finished);
        when(policy.maxHistory()).thenReturn(Duration.ofDays(730));
        assertThat(schedule.fullSyncDue(account, now)).isFalse();
    }

    /** History refresh: every 30 days (default) for authorized accounts with data on platforms that revise history. */
    @Test
    void olderDaysAreReadAgainEveryThirtyDaysWhereThePlatformRevisesThem() {
        Instant now = Instant.parse("2026-11-18T02:00:00Z");
        LocalDate through = LocalDate.parse("2026-11-15");
        PlatformIntegrationRegistry registry = mock(PlatformIntegrationRegistry.class);
        PlatformDataPolicy policy = mock(PlatformDataPolicy.class);
        when(registry.isImplemented(PlatformCode.YOUTUBE)).thenReturn(true);
        when(registry.dataPolicy(PlatformCode.YOUTUBE)).thenReturn(policy);
        when(policy.revisesHistory()).thenReturn(true);
        AccountSyncStateRepository state = mock(AccountSyncStateRepository.class);
        SyncProperties properties = new SyncProperties(true, "w", null, null, 4, null, 0, null, null, null, null, 0, 0, 0,
                null, null, null, null, null, 0, 0, null, null, null, null, null, 0);
        SyncSchedule schedule = new SyncSchedule(registry, mock(DataAvailabilityService.class), properties, state,
                Clock.fixed(now, ZoneOffset.UTC));
        PlatformAccount account = account(through);

        // Never refreshed (accounts imported before this existed): due at once.
        when(state.findAll(account.getId())).thenReturn(Map.of());
        assertThat(schedule.historyRefreshDue(account, now)).isTrue();
        // Refreshed 29 days ago: not due; 30 days ago: due.
        when(state.findAll(account.getId())).thenReturn(Map.of(AccountSyncStateRepository.HISTORY_REFRESHED_AT,
                now.minus(Duration.ofDays(29)).toString()));
        assertThat(schedule.historyRefreshDue(account, now)).isFalse();
        when(state.findAll(account.getId())).thenReturn(Map.of(AccountSyncStateRepository.HISTORY_REFRESHED_AT,
                now.minus(Duration.ofDays(30)).toString()));
        assertThat(schedule.historyRefreshDue(account, now)).isTrue();

        // Not for accounts without stored days, public accounts, or platforms that do not revise older days.
        assertThat(schedule.historyRefreshDue(account(null), now)).isFalse();
        PlatformAccount publicAccount = account(through);
        when(publicAccount.getAccessMode()).thenReturn(AccessMode.PUBLIC);
        assertThat(schedule.historyRefreshDue(publicAccount, now)).isFalse();
        when(policy.revisesHistory()).thenReturn(false);
        assertThat(schedule.historyRefreshDue(account, now)).isFalse();
    }
}
