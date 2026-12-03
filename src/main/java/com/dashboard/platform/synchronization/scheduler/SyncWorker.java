package com.dashboard.platform.synchronization.scheduler;

import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.synchronization.repository.SyncJobQueueRepository;
import com.dashboard.platform.synchronization.service.PlatformDataCollectionService;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Competing-consumer worker: claims due jobs with FOR UPDATE SKIP LOCKED (safe with several instances) and runs
 * them. Expired leases from crashed workers are returned to the queue first.
 *
 * <p>The scheduled worker runs up to {@code batch-size} jobs at the same time, each on its own virtual thread, and
 * claims more as soon as one finishes. A long analytics run or history import therefore never holds up a statistics
 * refresh (of the same account, which has its own track, or of another account).
 */
@Slf4j
@Component
public class SyncWorker {

    private final SyncJobQueueRepository queueRepository;
    private final PlatformDataCollectionService collectionService;
    private final SyncProperties properties;
    private final Clock clock;
    /** Free places for jobs running in the background (scheduled worker only). */
    private final Semaphore slots;
    /** Jobs this instance is running in the background; their leases are renewed on every poll. */
    private final Set<UUID> running = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public SyncWorker(SyncJobQueueRepository queueRepository, PlatformDataCollectionService collectionService,
            SyncProperties properties, Clock clock) {
        this.queueRepository = queueRepository;
        this.collectionService = collectionService;
        this.properties = properties;
        this.clock = clock;
        this.slots = new Semaphore(properties.batchSize());
    }

    /**
     * Renews the leases of the jobs this instance is running (a long collector call must not let another poll take its
     * job for crashed), returns expired ones of crashed workers to the queue, then claims as many due jobs as there
     * are free places and starts them; returns at once.
     */
    @Scheduled(fixedDelayString = "${pdd.sync.worker-poll-interval:PT10S}", initialDelayString = "PT15S")
    public void poll() {
        Instant now = clock.instant();
        if (!running.isEmpty()) {
            queueRepository.extendLeases(Set.copyOf(running), properties.workerId(), now.plus(properties.leaseDuration()));
        }
        int free = slots.availablePermits();
        if (free == 0) {
            return;
        }
        requeueExpired(now);
        for (UUID jobId : queueRepository.claimDue(properties.workerId(), now, now.plus(properties.leaseDuration()), free)) {
            slots.acquireUninterruptibly();
            running.add(jobId);
            executor.execute(() -> {
                try {
                    collectionService.execute(jobId);
                } catch (RuntimeException e) {
                    log.error("Sync job {} ended with an unexpected error", jobId, e);
                } finally {
                    running.remove(jobId);
                    slots.release();
                }
            });
        }
    }

    /** Claims and executes one batch on the calling thread; returns the number of jobs processed. */
    public int runOnce() {
        Instant now = clock.instant();
        requeueExpired(now);
        List<UUID> jobs = queueRepository.claimDue(properties.workerId(), now, now.plus(properties.leaseDuration()),
                properties.batchSize());
        jobs.forEach(collectionService::execute);
        return jobs.size();
    }

    private void requeueExpired(Instant now) {
        int requeued = queueRepository.requeueExpiredLeases(now);
        if (requeued > 0) {
            log.warn("Re-queued {} sync job(s) with expired leases", requeued);
        }
    }

    /** Lets running jobs finish their current step; unfinished ones resume from their cursor after the lease expires. */
    @PreDestroy
    void shutdown() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow();
        }
    }
}
