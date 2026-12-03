package com.dashboard.platform.synchronization.dto.response;

import java.util.List;

public record SyncJobDetailResponse(SyncJobResponse job, List<SyncLogResponse> logs) {
}
