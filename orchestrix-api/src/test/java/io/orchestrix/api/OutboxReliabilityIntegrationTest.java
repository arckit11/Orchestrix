package io.orchestrix.api;

import io.orchestrix.api.outbox.OutboxPublisher;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// The publisher is enabled here; the long delay keeps the background schedule out of the way
@SpringBootTest(properties = {
        "orchestrix.outbox.publisher.enabled=true",
        "orchestrix.outbox.publisher.fixed-delay=3600000"
})
@Import(TestcontainersConfiguration.class)
class OutboxReliabilityIntegrationTest {

    @Autowired OutboxPublisher publisher;
    @Autowired OutboxEventRepository outbox;
    @Autowired JobRepository jobs;
    @MockBean KafkaTemplate<String, String> kafka;

    private final List<Boolean> transactionActive = new ArrayList<>();

    @BeforeEach
    void clean() throws InterruptedException {
        Thread.sleep(500); // let the initial scheduled run finish
        outbox.deleteAll();
    }

    private void kafkaAnswers(Exception failure) {
        when(kafka.send(org.mockito.ArgumentMatchers.<ProducerRecord<String, String>>any())).thenAnswer(invocation -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            if (failure != null) {
                return CompletableFuture.failedFuture(failure);
            }
            ProducerRecord<String, String> record = invocation.getArgument(0);
            var metadata = new RecordMetadata(new TopicPartition(record.topic(), 0), 0, 0, 0, 0, 0);
            return CompletableFuture.completedFuture(new SendResult<>(record, metadata));
        });
    }

    private OutboxEvent pendingEvent(UUID jobId) {
        return outbox.save(OutboxEvent.builder().id(UUID.randomUUID()).aggregateType("JOB")
                .aggregateId(jobId).eventType("JOB_SUBMITTED").payload("{}").build());
    }

    @Test
    @DisplayName("The scheduled path publishes inside a transaction and marks the job QUEUED")
    void scheduledPublishIsTransactional() {
        Job job = jobs.save(Job.builder().id(UUID.randomUUID()).tenantId("t").type("echo").payload("{}").build());
        pendingEvent(job.getId());
        kafkaAnswers(null);

        publisher.scheduledPublish();

        assertThat(transactionActive).containsExactly(true);
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(JobStatus.QUEUED);
    }

    @Test
    @DisplayName("A long Kafka outage never discards an event")
    void outageKeepsEventPending() {
        OutboxEvent event = pendingEvent(UUID.randomUUID());
        kafkaAnswers(new TimeoutException("broker down"));

        for (int i = 0; i < 12; i++) {
            publisher.scheduledPublish();
        }

        OutboxEvent stored = outbox.findById(event.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(stored.getAttempts()).isEqualTo(12);
    }

    @Test
    @DisplayName("An event that can never be published ends up FAILED")
    void permanentErrorFails() {
        OutboxEvent event = pendingEvent(UUID.randomUUID());
        kafkaAnswers(new RecordTooLargeException("too big"));

        for (int i = 0; i < 6; i++) {
            publisher.publishPendingEvents();
        }

        assertThat(outbox.findById(event.getId()).orElseThrow().getStatus()).isEqualTo(OutboxStatus.FAILED);
    }

    @Test
    @DisplayName("Published events are removed after the retention period")
    void cleanup() {
        OutboxEvent old = pendingEvent(UUID.randomUUID());
        old.markPublished(Instant.now().minus(30, ChronoUnit.DAYS));
        outbox.save(old);
        OutboxEvent fresh = pendingEvent(UUID.randomUUID());

        assertThat(publisher.deleteExpiredEvents()).isEqualTo(1);
        assertThat(outbox.findById(fresh.getId())).isPresent();
    }
}
