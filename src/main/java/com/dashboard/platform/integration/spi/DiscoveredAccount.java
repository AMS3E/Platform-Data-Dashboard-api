package com.dashboard.platform.integration.spi;

import com.dashboard.platform.common.domain.AccountType;
import java.util.List;
import java.util.Set;

/**
 * An account an authorization can access (or a resolved public channel).
 *
 * @param reportingTimezone IANA zone in which the platform reports daily values
 * @param eligible          false when the account cannot provide analytics (reason in {@code ineligibleReason})
 * @param statistics        headline counts reported by the platform at discovery time, shown as-is to help the
 *                          owner choose (for example subscribers, views and videos of a YouTube channel)
 */
public record DiscoveredAccount(String externalAccountId, AccountType accountType, String displayName,
        String handle, String avatarUrl, String externalParentId, String reportingTimezone, String currencyCode,
        Set<String> availablePermissions, boolean eligible, String ineligibleReason, List<Statistic> statistics) {

    public DiscoveredAccount {
        availablePermissions = availablePermissions == null ? Set.of() : Set.copyOf(availablePermissions);
        statistics = statistics == null ? List.of() : List.copyOf(statistics);
        if (reportingTimezone == null || reportingTimezone.isBlank()) {
            reportingTimezone = "UTC";
        }
    }

    /** Without headline statistics. */
    public DiscoveredAccount(String externalAccountId, AccountType accountType, String displayName, String handle,
            String avatarUrl, String externalParentId, String reportingTimezone, String currencyCode,
            Set<String> availablePermissions, boolean eligible, String ineligibleReason) {
        this(externalAccountId, accountType, displayName, handle, avatarUrl, externalParentId, reportingTimezone,
                currencyCode, availablePermissions, eligible, ineligibleReason, List.of());
    }

    /** A platform-reported count; {@code code} is stable (for example {@code subscribers}), {@code label} is for display. */
    public record Statistic(String code, String label, long value) {
    }
}
