package com.dashboard.platform.synchronization.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;

/**
 * Optional body of a bulk manual sync: only these of the caller's accounts. Ids of removed accounts or of other users'
 * accounts are ignored (not counted), so the response never reveals whether they exist.
 */
public record BulkSyncRequest(@Size(max = 500) Set<@NotNull UUID> accountIds) {
}
