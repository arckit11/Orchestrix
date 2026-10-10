package io.orchestrix.api.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Scheduled and programmatic publisher for the Transactional Outbox Pattern.
 *
 * <p>Concurrency Control:
 * Uses PostgreSQL {@code FOR UPDATE SKIP LOCKED} to prevent multiple publisher instances
 * from claiming and publishing the same outbox events concurrently.</p>
 *
 * <p>Delivery Semantics:
 * Guarantees at-least-once delivery to Apache Kafka. The outbox event is only marked
 * {@code PUBLISHED} after explicit broker acknowledgment (ack=all).</p>
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxProperties outboxProperties;
    private final ObjectMapper objectMapper;
    private final String jobsTopic;

    public OutboxPublisher(OutboxEventRepository outboxEventRepository,
                           KafkaTemplate<String, String> kafkaTemplate,
                           OutboxProperties outboxProperties,
                           ObjectMapper objectMapper,
                           @Value("${orchestrix.kafka.topics.jobs:orchestrix.jobs}") String jobsTopic) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.outboxProperties = outboxProperties;
        this.objectMapper = objectMapper;
        this.jobsTopic = jobsTopic;
    }

    /**
     * Scheduled polling tick.
     */
    @Scheduled(fixedDelayString = "${orchestrix.outbox.publisher.fixed-delay:1000}")
    public void scheduledPublish() {
        if (!outboxProperties.isEnabled()) {
            return;
        }
        publishPendingEvents();
    }

    /**
     * Processes a batch of pending events.
     * Can be invoked either by the scheduler or directly in tests.
     *
     * @return number of events successfully published in this invocation
     */
    @Transactional
    public int publishPendingEvents() {
        List<OutboxEvent> events = outboxEventRepository.findPendingEventsForUpdate(outboxProperties.getBatchSize());
        if (events.isEmpty()) {
            return 0;
        }

        log.debug("Acquired {} pending outbox events for publishing", events.size());
        int publishedCount = 0;

        for (OutboxEvent event : events) {
            String key = event.getAggregateId().toString();
            String payload = event.getPayload();

            ProducerRecord<String, String> record = new ProducerRecord<>(jobsTopic, key, payload);
            record.headers().add("X-Event-Type", event.getEventType().getBytes(StandardCharsets.UTF_8));
            record.headers().add("X-Aggregate-Id", key.getBytes(StandardCharsets.UTF_8));

            String correlationId = extractCorrelationId(payload);
            if (correlationId != null) {
                record.headers().add("X-Correlation-Id", correlationId.getBytes(StandardCharsets.UTF_8));
            }

            try {
                CompletableFuture<SendResult<String, String>> future = kafkaTemplate.send(record);
                SendResult<String, String> result = future.get(5, TimeUnit.SECONDS);

                event.markPublished(Instant.now());
                publishedCount++;

                log.info("Successfully published outbox event to Kafka: id={}, aggregateId={}, topic={}, partition={}, offset={}",
                        event.getId(), event.getAggregateId(), jobsTopic,
                        result.getRecordMetadata().partition(),
                        result.getRecordMetadata().offset());
            } catch (Exception e) {
                log.warn("Failed to publish outbox event to Kafka: id={}, aggregateId={}, attempts={}, error={}",
                        event.getId(), event.getAggregateId(), event.getAttempts() + 1, e.getMessage());
                event.recordFailure(outboxProperties.getMaxAttempts());
                // Break batch on Kafka broker error to avoid repeatedly timing out remaining events in this tick
                break;
            }
        }

        outboxEventRepository.saveAllAndFlush(events);
        return publishedCount;
    }

    private String extractCorrelationId(String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(payload);
            if (node.hasNonNull("correlationId")) {
                return node.get("correlationId").asText();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
