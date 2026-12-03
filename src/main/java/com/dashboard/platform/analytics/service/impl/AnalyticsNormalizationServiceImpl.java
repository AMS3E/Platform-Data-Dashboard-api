package com.dashboard.platform.analytics.service.impl;

import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.analytics.repository.MetricRow;
import com.dashboard.platform.analytics.repository.MetricWriteRepository;
import com.dashboard.platform.analytics.service.AnalyticsNormalizationService;
import com.dashboard.platform.analytics.service.NormalizationResult;
import com.dashboard.platform.common.domain.ContentType;
import com.dashboard.platform.common.domain.PeriodType;
import com.dashboard.platform.common.domain.QualityFlag;
import com.dashboard.platform.integration.spi.CollectionResult;
import com.dashboard.platform.integration.spi.ContentMetricsUpdate;
import com.dashboard.platform.integration.spi.ContentObservation;
import com.dashboard.platform.integration.spi.MetricObservation;
import com.dashboard.platform.metric.entity.MetricDefinition;
import com.dashboard.platform.metric.entity.MetricScope;
import com.dashboard.platform.metric.service.MetricDefinitionService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsNormalizationServiceImpl implements AnalyticsNormalizationService {

    private final MetricDefinitionService metricDefinitionService;
    private final MetricWriteRepository writeRepository;
    private final Clock clock;

    @Override
    @Transactional
    public NormalizationResult persist(PlatformAccount account, CollectionResult result, UUID syncJobId,
            int settlingDays) {
        Map<String, MetricDefinition> definitions = metricDefinitionService.definitionsByCode(account.getPlatform());
        Instant now = clock.instant();
        LocalDate settlingFrom = LocalDate.now(clock.withZone(account.zoneId())).minusDays(settlingDays);
        Set<String> warnings = new LinkedHashSet<>(result.warnings());

        List<MetricRow> accountRows = new ArrayList<>();
        for (MetricObservation observation : result.observations()) {
            toRow(account.getId(), observation, definitions, MetricScope.ACCOUNT, settlingFrom, warnings)
                    .ifPresent(accountRows::add);
        }
        int accountWritten = writeRepository.upsertAccountMetrics(accountRows, syncJobId, now);
        // Snapshot values (subscribers, followers, lifetime views) are also kept per hour for the live-counter charts.
        writeRepository.upsertSamples(accountRows.stream()
                .filter(r -> r.periodType() == PeriodType.INSTANT && (r.dimensionKey() == null || r.dimensionKey().isEmpty()))
                .toList(), now);

        int contentWritten = 0;
        for (ContentObservation item : result.content()) {
            UUID itemId = writeRepository.upsertContentItem(account.getId(), item, account.getAccessMode(), now);
            List<MetricRow> rows = new ArrayList<>();
            for (MetricObservation observation : item.metrics()) {
                toRow(itemId, observation, definitions, MetricScope.CONTENT, settlingFrom, warnings).ifPresent(rows::add);
            }
            contentWritten += writeRepository.upsertContentMetrics(rows, syncJobId, now);
        }
        if (!result.contentUpdates().isEmpty()) {
            Map<String, UUID> itemIds = writeRepository.findContentItemIds(account.getId(),
                    result.contentUpdates().stream().map(ContentMetricsUpdate::externalContentId).toList());
            List<MetricRow> rows = new ArrayList<>();
            for (ContentMetricsUpdate update : result.contentUpdates()) {
                UUID itemId = itemIds.get(update.externalContentId());
                if (itemId == null) {
                    continue; // not (or no longer) stored, e.g. a deleted video still listed in a bulk report
                }
                for (MetricObservation observation : update.metrics()) {
                    toRow(itemId, observation, definitions, MetricScope.CONTENT, settlingFrom, warnings).ifPresent(rows::add);
                }
            }
            contentWritten += writeRepository.upsertContentMetrics(rows, syncJobId, now);
            Map<String, ContentType> inferred = new HashMap<>();
            result.contentUpdates().stream().filter(u -> u.contentType() != null && itemIds.containsKey(u.externalContentId()))
                    .forEach(u -> inferred.put(u.externalContentId(), u.contentType()));
            writeRepository.updateInferredContentTypes(account.getId(), inferred);
        }
        if (!result.removedContentIds().isEmpty()) {
            writeRepository.markContentRemoved(account.getId(), result.removedContentIds(), now);
        }
        LocalDate earliest = writeRepository.earliestAccountDataDate(account.getId()).orElse(null);
        LocalDate latest = writeRepository.latestDailyDataDate(account.getId()).orElse(null);
        return new NormalizationResult(accountWritten, contentWritten, List.copyOf(warnings), earliest, latest);
    }

    private java.util.Optional<MetricRow> toRow(UUID subjectId, MetricObservation observation,
            Map<String, MetricDefinition> definitions, MetricScope expectedScope, LocalDate settlingFrom,
            Set<String> warnings) {
        MetricDefinition definition = definitions.get(observation.metricCode());
        if (definition == null) {
            warnings.add("Ignored a value for an unknown metric (" + observation.metricCode() + ").");
            return java.util.Optional.empty();
        }
        if (definition.getScope() != expectedScope) {
            warnings.add("Ignored " + observation.metricCode() + ": wrong scope.");
            return java.util.Optional.empty();
        }
        if (!definition.getSupportedPeriods().contains(observation.periodType().name())) {
            warnings.add("Ignored " + observation.metricCode() + " for unsupported period " + observation.periodType() + ".");
            return java.util.Optional.empty();
        }
        if (observation.value() == null || observation.periodEnd().isBefore(observation.periodStart())) {
            return java.util.Optional.empty();
        }
        Set<String> flags = observation.flags().stream().map(QualityFlag::name)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (observation.periodType() != PeriodType.INSTANT && !observation.periodEnd().isBefore(settlingFrom)) {
            flags.add(QualityFlag.PROVISIONAL.name());
        }
        return java.util.Optional.of(new MetricRow(subjectId, definition.getId(), observation.periodType(),
                observation.periodStart(), observation.periodEnd(), observation.dimensionKey(),
                observation.dimensionValue(), observation.value(), observation.accessBasis(), flags));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> contentCollectedSince(UUID accountId, Instant since) {
        return new HashSet<>(writeRepository.contentIdsRefreshedSince(accountId, since));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> activeContentIds(UUID accountId) {
        return writeRepository.activeContentIds(accountId);
    }
}
