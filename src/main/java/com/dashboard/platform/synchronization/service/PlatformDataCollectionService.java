package com.dashboard.platform.synchronization.service;

import java.util.UUID;

/** Executes one claimed sync job: collects from the platform, normalises, stores and records the outcome. */
public interface PlatformDataCollectionService {

    void execute(UUID jobId);
}
