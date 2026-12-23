package io.orchestrix.api.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publisher side of the Transactional Outbox Pattern.
 *
 * <p>Each batch runs in its own transaction, opened explicitly so that it applies however the
 * method is invoked. The {@code FOR UPDATE SKIP LOCKED} row locks are therefore held until the
 * batch commits, which stops publisher instances from claiming the same events.</p>
 *
 * <p>Delivery is at-least-once. A broker outage never discards events: they stay
 * {@code PENDING} and are retried. Only errors that can never succeed (for example a record
 * that is too large) move an event to {@code FAILED}.</p>
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository outboxEventRepository;
    private final JobRepository jobRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxProperties outboxProperties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final String jobsTopic;
    private final String deadLetterTopic;

    @Autowired
    public OutboxPublisher(OutboxEventRepository outboxEventRepository,
                           JobRepository jobRepository,
                           KafkaTemplate<String, String> kafkaTemplate,
                           OutboxProperties outboxProperties,
                           ObjectMapper objectMapper,
                           PlatformTransactionManager transactionManager,
                           MeterRegistry meterRegistry,
                           @Value("${orchestrix.kafka.topics.jobs:orchestrix.jobs}") String jobsTopic,
                           @Value("${orchestrix.kafka.topics.jobs-dlq:orchestrix.jobs.dlq}") String deadLetterTopic) {
        this.outboxEventRepository = outboxEventRepository;
        this.jobRepository = jobRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.outboxProperties = outboxProperties;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
        this.jobsTopic = jobsTopic;
        this.deadLetterTopic = deadLetterTopic;
        Gauge.builder("orchestrix.outbox.pending", outboxEventRepository,
                        repository -> repository.countByStatus(OutboxStatus.PENDING))
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${orchestrix.outbox.publisher.fixed-delay:1000}")
    public void scheduledPublish() {
        if (outboxProperties.isEnabled()) {
            publishPendingEvents();
        }
    }

    @Scheduled(fixedDelayString = "${orchestrix.outbox.publisher.cleanup-interval:3600000}")
    public void scheduledCleanup() {
        if (outboxProperties.isEnabled()) {
            deleteExpiredEvents();
        }
    }

    /** Deletes published events older than the retention period. */
    public int deleteExpiredEvents() {
        Instant cutoff = Instant.now().minus(outboxProperties.getRetention());
        Integer deleted = transaction.execute(status -> outboxEventRepository.deletePublishedBefore(cutoff));
        return deleted == null ? 0 : deleted;
    }

    /**
     * Publishes one batch of pending events.
     *
     * @return number of events successfully published in this invocation
     */
    public int publishPendingEvents() {
        Integer published = transaction.execute(status -> publishBatch());
        return published == null ? 0 : published;
    }

    private int publishBatch() {
        List<OutboxEvent> events = outboxEventRepository.findPendingEventsForUpdate(outboxProperties.getBatchSize());
        if (events.isEmpty()) {
            return 0;
        }

        int publishedCount = 0;
        List<UUID> dispatchedJobs = new ArrayList<>();

        for (OutboxEvent event : events) {
            try {
                SendResult<String, String> result = kafkaTemplate.send(toRecord(event)).get(5, TimeUnit.SECONDS);
                event.markPublished(Instant.now());
                publishedCount++;
                if (!JobSubmittedEvent.DEAD_LETTER_EVENT_TYPE.equals(event.getEventType())) {
                    dispatchedJobs.add(event.getAggregateId());
                }
                log.info("Published outbox event: id={}, aggregateId={}, topic={}, partition={}, offset={}",
                        event.getId(), event.getAggregateId(), result.getRecordMetadata().topic(),
                        result.getRecordMetadata().partition(), result.getRecordMetadata().offset());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (isPermanent(e)) {
                    event.recordFailure(outboxProperties.getMaxAttempts());
                    log.error("Outbox event can not be published: id={}, aggregateId={}, status={}",
                            event.getId(), event.getAggregateId(), event.getStatus(), e);
                    continue;
                }
                event.incrementAttempts();
                log.warn("Kafka unavailable, will retry outbox event: id={}, aggregateId={}, attempts={}, error={}",
                        event.getId(), event.getAggregateId(), event.getAttempts(), e.getMessage());
                // Stop here so the remaining events do not each wait for the same timeout
                break;
            }
        }

        outboxEventRepository.saveAllAndFlush(events);
        // Done last so that job rows are locked only for the commit itself
        Instant now = Instant.now();
        dispatchedJobs.forEach(jobId -> jobRepository.markQueued(jobId, now));
        return publishedCount;
    }

    private ProducerRecord<String, String> toRecord(OutboxEvent event) {
        String topic = JobSubmittedEvent.DEAD_LETTER_EVENT_TYPE.equals(event.getEventType()) ? deadLetterTopic : jobsTopic;
        String key = event.getAggregateId().toString();
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, event.getPayload());
        record.headers().add("X-Event-Type", event.getEventType().getBytes(StandardCharsets.UTF_8));
        record.headers().add("X-Aggregate-Id", key.getBytes(StandardCharsets.UTF_8));
        String correlationId = extractCorrelationId(event.getPayload());
        if (correlationId != null) {
            record.headers().add("X-Correlation-Id", correlationId.getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }

    private static boolean isPermanent(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof RecordTooLargeException
                    || cause instanceof SerializationException
                    || cause instanceof InvalidTopicException) {
                return true;
            }
        }
        return false;
    }

    private String extractCorrelationId(String payload) {
        try {
            JsonNode node = objectMapper.readTree(payload);
            return node.hasNonNull("correlationId") ? node.get("correlationId").asText() : null;
        } catch (Exception e) {
            log.debug("Outbox payload has no readable correlation id", e);
            return null;
        }
    }
}
