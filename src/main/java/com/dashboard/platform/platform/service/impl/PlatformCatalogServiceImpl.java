package com.dashboard.platform.platform.service.impl;

import com.dashboard.platform.account.service.AccountPlatformSummary;
import com.dashboard.platform.account.service.PlatformAccountService;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.integration.service.PlatformIntegrationRegistry;
import com.dashboard.platform.platform.dto.IntegrationHealth;
import com.dashboard.platform.platform.dto.response.IntegrationResponse;
import com.dashboard.platform.platform.entity.ConnectionStatus;
import com.dashboard.platform.platform.entity.Platform;
import com.dashboard.platform.platform.entity.PlatformConnection;
import com.dashboard.platform.platform.repository.PlatformConnectionRepository;
import com.dashboard.platform.platform.repository.PlatformRepository;
import com.dashboard.platform.platform.service.PlatformCatalogService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlatformCatalogServiceImpl implements PlatformCatalogService {

    private final PlatformRepository platformRepository;
    private final PlatformConnectionRepository connectionRepository;
    private final PlatformAccountService accountService;
    private final PlatformIntegrationRegistry registry;

    @Override
    public List<IntegrationResponse> listIntegrations(UUID ownerUserId) {
        List<PlatformConnection> connections = connectionRepository.findByOwnerUserIdAndStatusNot(ownerUserId,
                ConnectionStatus.DISCONNECTED);
        Map<PlatformCode, AccountPlatformSummary> accounts = accountService.summarizeByPlatform(ownerUserId).stream()
                .collect(Collectors.toMap(AccountPlatformSummary::platform, Function.identity()));
        List<IntegrationResponse> result = new ArrayList<>();
        for (Platform platform : platformRepository.findAllByOrderByIdAsc()) {
            PlatformCode code = PlatformCode.fromId(platform.getId());
            List<PlatformConnection> own = connections.stream().filter(c -> c.getPlatform() == code).toList();
            AccountPlatformSummary summary = accounts.get(code);
            long accountCount = summary == null ? 0 : summary.accountCount();
            boolean connectionProblem = own.stream().anyMatch(c -> c.getStatus() != ConnectionStatus.ACTIVE);
            boolean accountProblem = summary != null && summary.needingAttention() > 0;
            IntegrationHealth health = own.isEmpty() && accountCount == 0 ? IntegrationHealth.NOT_CONNECTED
                    : connectionProblem || accountProblem ? IntegrationHealth.ATTENTION_REQUIRED : IntegrationHealth.HEALTHY;
            // Connecting needs the OAuth client; public tracking (YouTube) only needs the API key.
            boolean configured = registry.isConfigured(code);
            boolean publicAccessConfigured = platform.isSupportsPublicAccess()
                    && registry.publicResolver(code).map(r -> r.isConfigured()).orElse(false);
            result.add(new IntegrationResponse(code, code.slug(), platform.getDisplayName(), platform.getApiVersion(),
                    platform.isEnabled() && registry.isImplemented(code), configured, platform.isSupportsPublicAccess(),
                    publicAccessConfigured, own.size(), accountCount, health,
                    summary == null ? null : summary.lastSuccessfulSyncAt(),
                    configured && registry.isImplemented(code)
                            ? registry.oauthClient(code).setupIssue().orElse(null) : null));
        }
        return result;
    }
}
