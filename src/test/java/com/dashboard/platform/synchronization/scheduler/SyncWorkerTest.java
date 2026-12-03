package com.dashboard.platform.synchronization.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dashboard.platform.config.SyncProperties;
import com.dashboard.platform.synchronization.repository.SyncJobQueueRepository;
import com.dashboard.platform.synchronization.service.PlatformDataCollectionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** The background worker runs jobs in parallel and keeps their leases while they run. */
class SyncWorkerTest {

    static SyncProperties properties() {
        return new SyncProperties(true, "worker-1", null, null, 4, null, 0, null, null, null, null, 0, 0, 0, null, null,
                null, null, null, 0, 0, null, null, null, null, null, 0);
    }

    @Test
    void aLongRunningJobKeepsItsLeaseInsteadOfBeingTakenForCrashed() throws Exception {
        SyncJobQueueRepository queue = mock(SyncJobQueueRepository.class);
        PlatformDataCollectionService collection = mock(PlatformDataCollectionService.class);
        UUID jobId = UUID.randomUUID();
        when(queue.claimDue(any(), any(), any(), anyInt())).thenReturn(List.of(jobId)).thenReturn(List.of());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(collection).execute(jobId);
        SyncWorker worker = new SyncWorker(queue, collection, properties(),
                Clock.fixed(Instant.parse("2026-11-17T04:00:00Z"), ZoneOffset.UTC));

        worker.poll();
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        // The first poll had nothing running; the next one renews the running job's lease before it re-queues the
        // expired leases of crashed workers.
        verify(queue, never()).extendLeases(any(), any(), any());
        worker.poll();
        InOrder order = inOrder(queue);
        order.verify(queue).extendLeases(eq(Set.of(jobId)), eq("worker-1"), eq(Instant.parse("2026-11-17T04:15:00Z")));
        order.verify(queue).requeueExpiredLeases(any());

        release.countDown();
        worker.shutdown();
    }
}
