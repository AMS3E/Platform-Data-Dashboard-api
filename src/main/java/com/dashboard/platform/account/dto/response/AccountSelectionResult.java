package com.dashboard.platform.account.dto.response;

import com.dashboard.platform.account.dto.SelectionOutcome;
import java.util.UUID;

public record AccountSelectionResult(String externalAccountId, SelectionOutcome outcome, UUID accountId,
        UUID syncJobId, String message) {
}
