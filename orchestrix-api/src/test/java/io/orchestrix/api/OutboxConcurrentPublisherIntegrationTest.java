package io.orchestrix.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.outbox.OutboxProperties;
import io.orchestrix.api.outbox.OutboxPublisher;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests verifying concurrent Outbox Publisher instances using PostgreSQL
 * {@code FOR UPDATE SKIP LOCKED} semantics (Phase 3 Requirement 20.F).
 */
@SpringBootTest(properties = "orchestrix.outbox.publisher.enabled=false")
@Import(TestcontainersConfiguration.class)
class OutboxConcurrentPublisherIntegrationTest {

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("Requirement 20.F: Multiple concurrent publishers process disjoint event subsets without duplicate claims")
    void shouldConcurrentlyPublishEventsWithoutContentionOrDuplicates() throws Exception {
        int totalEvents = 30;
        int threadCount = 4;

        // 1. Seed pending outbox events
        for (int i = 0; i < totalEvents; i++) {
            UUID jobId = UUID.randomUUID();
            JobSubmittedEvent event = JobSubmittedEvent.builder()
                    .eventId(UUID.randomUUID())
                    .jobId(jobId)
                    .tenantId("tenant-concurrency")
                    .jobType("batch.process")
                    .priority(JobPriority.NORMAL)
                    .occurredAt(Instant.now())
                    .correlationId("corr-concurrent-" + i)
                    .payload("{\"index\": " + i + "}")
                    .build();

            OutboxEvent outboxEvent = OutboxEvent.builder()
                    .id(UUID.randomUUID())
                    .aggregateType("JOB")
                    .aggregateId(jobId)
                    .eventType(JobSubmittedEvent.EVENT_TYPE)
                    .payload(objectMapper.writeValueAsString(event))
                    .status(OutboxStatus.PENDING)
                    .build();

            outboxEventRepository.save(outboxEvent);
        }
        outboxEventRepository.flush();

        assertThat(outboxEventRepository.countByStatus(OutboxStatus.PENDING)).isEqualTo(totalEvents);

        // 2. Launch concurrent publisher tasks simultaneously
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger totalPublishedByThreads = new AtomicInteger(0);

        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < threadCount; i++) {
            tasks.add(() -> {
                startGate.await();
                int published = 0;
                // Keep polling while there are pending events
                while (true) {
                    int count = outboxPublisher.publishPendingEvents();
                    if (count == 0) {
                        break;
                    }
                    published += count;
                }
                return published;
            });
        }

        List<Future<Integer>> futures = new ArrayList<>();
        for (var task : tasks) {
            futures.add(executor.submit(task));
        }

        // Release all threads simultaneously
        startGate.countDown();

        for (var future : futures) {
            totalPublishedByThreads.addAndGet(future.get(30, TimeUnit.SECONDS));
        }
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);

        // 3. Verify exactly totalEvents published in total across all threads
        assertThat(totalPublishedByThreads.get()).isEqualTo(totalEvents);

        // 4. Verify all records in PostgreSQL are now PUBLISHED with zero PENDING remaining
        assertThat(outboxEventRepository.countByStatus(OutboxStatus.PUBLISHED)).isEqualTo(totalEvents);
        assertThat(outboxEventRepository.countByStatus(OutboxStatus.PENDING)).isZero();
    }
}
