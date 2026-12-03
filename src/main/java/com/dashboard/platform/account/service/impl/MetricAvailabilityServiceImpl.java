package com.dashboard.platform.account.service.impl;

import com.dashboard.platform.account.dto.MetricDataState;
import com.dashboard.platform.account.dto.response.MetricCapabilityResponse;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.account.service.MetricAvailabilityService;
import com.dashboard.platform.analytics.repository.MetricWriteRepository;
import com.dashboard.platform.analytics.repository.StoredDateSpan;
import com.dashboard.platform.common.domain.AccessMode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.integration.spi.MetricCapability;
import com.dashboard.platform.metric.entity.Aggregation;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.entity.MetricKind;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import com.dashboard.platform.synchronization.dto.SyncState;
import com.dashboard.platform.synchronization.dto.response.AccountSyncStatusResponse;
import com.dashboard.platform.synchronization.repository.AccountSyncStateRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Combines what the platform can provide (the collector's capabilities), how far each metric is stored and the
 * account's sync outcome into one data state per metric, so a missing value is never shown without its reason and
 * never as zero.
 */
@Service
@RequiredArgsConstructor
public class MetricAvailabilityServiceImpl implements MetricAvailabilityService {

    private final PlatformIntegrationRegistry registry;
    private final MetricWriteRepository metricRepository;
    private final AccountSyncStateRepository syncStateRepository;
    private final MetricDefinitionService definitionService;

    @Override
    @Transactional(readOnly = true)
    public List<MetricCapabilityResponse> availability(PlatformAccount account, AccountContext context,
            AccountSyncStatusResponse status) {
        List<MetricCapability> capabilities = registry.collector(account.getPlatform())
                .capabilities(context, syncStateRepository.findAll(account.getId()));
        Map<String, StoredDateSpan> spans = metricRepository.storedDateSpans(account.getId());
        Map<String, MetricDefinition> definitions = definitionService.definitionsByCode(account.getPlatform());
        java.util.Set<String> active = metricRepository.dailyMetricsActiveSince(account.getId(),
                LocalDate.now(java.time.ZoneOffset.UTC).minusDays(INACTIVE_AFTER_DAYS));
        return capabilities.stream()
                .map(c -> {
                    MetricCapabilityResponse response = toResponse(c, spans.get(c.metricCode()),
                            definitions.get(c.metricCode()), account, status);
                    MetricDefinition definition = definitions.get(c.metricCode());
                    // Daily values stored, but nothing other than zero lately: left out of the dashboard's lists.
                    boolean inactive = definition != null && definition.getSupportedPeriods().contains("DAY")
                            && response.firstDate() != null && !active.contains(c.metricCode());
                    return inactive ? new MetricCapabilityResponse(response.metricCode(), response.available(),
                            response.reason(), response.state(), response.firstDate(), response.latestDate(),
                            response.expectedBy(), response.expectedAt(), true) : response;
                })
                .toList();
    }

    private static MetricCapabilityResponse toResponse(MetricCapability capability, StoredDateSpan span,
            MetricDefinition definition, PlatformAccount account, AccountSyncStatusResponse status) {
        // Content metrics have no account-level span: their availability is the capability alone.
        StoredDateSpan dates = span == null ? StoredDateSpan.NONE : span;
        String platform = account.getPlatform().displayName();
        MetricDataState state;
        String reason = capability.reason();
        LocalDate expectedBy = null;
        switch (capability.status()) {
            case PERMISSION_REQUIRED -> state = MetricDataState.PERMISSION_REQUIRED;
            case UNSUPPORTED -> state = MetricDataState.UNSUPPORTED;
            default -> {
                String failure = failure(definition, account, status);
                if (failure != null) {
                    state = MetricDataState.FAILED;
                    reason = failure;
                } else if (span == null || dates.latest() != null) {
                    state = MetricDataState.AVAILABLE;
                    reason = null;
                } else if (capability.status() == MetricCapability.Status.AWAITING_FIRST_REPORT) {
                    state = MetricDataState.PENDING;
                    expectedBy = capability.expectedBy();
                } else if (status != null && status.state() == SyncState.IMPORTING) {
                    state = MetricDataState.PENDING;
                    reason = "Importing the history from " + platform + ".";
                } else if (account.getLastSuccessfulSyncAt() == null) {
                    state = MetricDataState.PENDING;
                    reason = "Waiting for the first sync.";
                } else if (definition != null && definition.isDerived()) {
                    // Measured or calculated by the dashboard (TikTok): nothing is missing from the platform.
                    state = MetricDataState.NO_DATA;
                    reason = definition.getKind() == MetricKind.FLOW
                            ? "Measured by the dashboard as the change between its syncs on two consecutive days ("
                                    + account.getReportingTimezone() + "); the first value appears the day after the "
                                    + "first sync."
                            : "Calculated by the dashboard from " + platform + "'s values; it appears after the next "
                                    + "complete sync.";
                } else {
                    state = MetricDataState.NO_DATA;
                    reason = platform + " has not returned any value for this metric yet.";
                }
            }
        }
        return new MetricCapabilityResponse(capability.metricCode(), capability.available(), reason, state,
                dates.first(), dates.latest(), expectedBy, expectedBy == null ? null : capability.expectedAt(), false);
    }

    /**
     * Why the last read of this metric failed: a lost sign-in, the failed track (current statistics for recorded
     * public counts, daily analytics otherwise) or a sync that keeps failing. Null when nothing failed.
     */
    private static String failure(MetricDefinition definition, PlatformAccount account, AccountSyncStatusResponse status) {
        boolean authorized = definition == null || definition.getAccessRequirement() == AccessMode.AUTHORIZED;
        if (status != null && status.state() == SyncState.AUTHORIZATION_EXPIRED && authorized) {
            return status.reason();
        }
        boolean statistics = definition != null && definition.getAggregation() == Aggregation.LAST
                && definition.getAccessRequirement() == AccessMode.PUBLIC;
        String error = statistics ? account.getStatisticsError() : account.getAnalyticsError();
        if (error != null && !error.isBlank()) {
            return error;
        }
        return status != null && status.state() == SyncState.SYNC_FAILED ? status.reason() : null;
    }
}
