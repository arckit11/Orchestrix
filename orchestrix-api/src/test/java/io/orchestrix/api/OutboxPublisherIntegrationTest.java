package io.orchestrix.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.outbox.OutboxProperties;
import io.orchestrix.api.outbox.OutboxPublisher;
import io.orchestrix.api.service.JobService;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration tests for the OutboxPublisher component verifying Kafka event publication,
 * broker failure handling, recovery, at-least-once delivery, and event contract schema (Phase 3 Requirement 20.B-G).
 */
@SpringBootTest(properties = "orchestrix.outbox.publisher.enabled=false")
@Import(TestcontainersConfiguration.class)
class OutboxPublisherIntegrationTest {

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JobService jobService;

    @Autowired
    private OutboxPublisher outboxPublisher;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired(required = false)
    private org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails kafkaConnectionDetails;

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String configuredBootstrapServers;

    @Value("${orchestrix.kafka.topics.jobs:orchestrix.jobs}")
    private String jobsTopic;

    private Consumer<String, String> testConsumer;

    @BeforeEach
    void setUp() {
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();

        String bootstrapServers = (kafkaConnectionDetails != null && !kafkaConnectionDetails.getBootstrapServers().isEmpty())
                ? String.join(",", kafkaConnectionDetails.getBootstrapServers())
                : configuredBootstrapServers;

        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-consumer-group-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());

        testConsumer = new KafkaConsumer<>(props);
        testConsumer.subscribe(Collections.singletonList(jobsTopic));
    }

    @AfterEach
    void tearDown() {
        if (testConsumer != null) {
            testConsumer.close();
        }
    }

    @Test
    @DisplayName("Requirement 20.B & 20.G: Outbox event is successfully published to Kafka and marked PUBLISHED")
    void shouldPublishPendingEventToKafkaAndMarkPublished() throws Exception {
        // 1. Create a job via service
        CreateJobRequest request = new CreateJobRequest(
                "tenant-finance",
                "invoice.generate",
                objectMapper.readTree("{\"invoiceId\": 1001, \"currency\": \"EUR\"}"),
                JobPriority.HIGH,
                null
        );
        var jobResponse = jobService.createJob(request);

        // Verify outbox event is initially PENDING
        List<OutboxEvent> initialEvents = outboxEventRepository.findAll();
        assertThat(initialEvents).hasSize(1);
        OutboxEvent initialEvent = initialEvents.getFirst();
        assertThat(initialEvent.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(initialEvent.getPublishedAt()).isNull();

        // 2. Trigger publisher
        int publishedCount = outboxPublisher.publishPendingEvents();
        assertThat(publishedCount).isEqualTo(1);

        // 3. Verify event state in PostgreSQL transitioned to PUBLISHED
        OutboxEvent updatedEvent = outboxEventRepository.findById(initialEvent.getId()).orElseThrow();
        assertThat(updatedEvent.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(updatedEvent.getPublishedAt()).isNotNull();

        // 4. Verify Kafka message received on orchestrix.jobs
        ConsumerRecord<String, String> record = pollSingleRecord(testConsumer, jobResponse.id().toString());
        assertThat(record).isNotNull();

        // Check Kafka Key is jobId (Requirement 14)
        assertThat(record.key()).isEqualTo(jobResponse.id().toString());

        // Check Kafka Headers
        Header eventTypeHeader = record.headers().lastHeader("X-Event-Type");
        assertThat(eventTypeHeader).isNotNull();
        assertThat(new String(eventTypeHeader.value(), StandardCharsets.UTF_8)).isEqualTo("JOB_SUBMITTED");

        Header aggregateIdHeader = record.headers().lastHeader("X-Aggregate-Id");
        assertThat(aggregateIdHeader).isNotNull();
        assertThat(new String(aggregateIdHeader.value(), StandardCharsets.UTF_8)).isEqualTo(jobResponse.id().toString());

        // Check Event Schema (Requirement 20.G)
        JsonNode payload = objectMapper.readTree(record.value());
        assertThat(payload.get("eventId").asText()).isNotEmpty();
        assertThat(payload.get("eventType").asText()).isEqualTo("JOB_SUBMITTED");
        assertThat(payload.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(payload.get("jobId").asText()).isEqualTo(jobResponse.id().toString());
        assertThat(payload.get("tenantId").asText()).isEqualTo("tenant-finance");
        assertThat(payload.get("jobType").asText()).isEqualTo("invoice.generate");
        assertThat(payload.get("priority").asText()).isEqualTo("HIGH");
        assertThat(payload.get("occurredAt").asText()).isNotEmpty();
        assertThat(payload.get("correlationId").asText()).isNotEmpty();
        assertThat(payload.get("payload").asText()).contains("invoiceId");
    }

    @Test
    @DisplayName("Requirement 20.C & 20.D: When Kafka fails, event remains PENDING, and recovers when Kafka is restored")
    void shouldKeepEventPendingOnKafkaFailureAndRecoverOnSubsequentAttempt() throws Exception {
        // 1. Create a job
        CreateJobRequest request = new CreateJobRequest(
                "tenant-crm",
                "email.notify",
                objectMapper.readTree("{\"to\": \"user@example.com\"}"),
                JobPriority.NORMAL,
                null
        );
        var jobResponse = jobService.createJob(request);

        OutboxEvent event = outboxEventRepository.findAll().getFirst();
        assertThat(event.getStatus()).isEqualTo(OutboxStatus.PENDING);

        // 2. Simulate Kafka failure using a publisher with a failing KafkaTemplate
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> brokenKafkaTemplate = mock(KafkaTemplate.class);
        when(brokenKafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new org.apache.kafka.common.errors.TimeoutException("Kafka broker unavailable")));

        OutboxPublisher failingPublisher = new OutboxPublisher(
                outboxEventRepository,
                jobRepository,
                brokenKafkaTemplate,
                outboxProperties,
                objectMapper,
                transactionManager,
                new SimpleMeterRegistry(),
                jobsTopic,
                jobsTopic + ".dlq"
        );

        // Trigger failing publisher
        int failedBatchCount = failingPublisher.publishPendingEvents();
        assertThat(failedBatchCount).isZero();

        // 3. Verify event remains PENDING in PostgreSQL with incremented attempts
        OutboxEvent failedEvent = outboxEventRepository.findById(event.getId()).orElseThrow();
        assertThat(failedEvent.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failedEvent.getAttempts()).isEqualTo(1);
        assertThat(failedEvent.getPublishedAt()).isNull();

        // 4. Recovery (Requirement 20.D): Trigger normal publisher when Kafka is healthy
        int recoveredCount = outboxPublisher.publishPendingEvents();
        assertThat(recoveredCount).isEqualTo(1);

        // Verify transitioned to PUBLISHED
        OutboxEvent recoveredEvent = outboxEventRepository.findById(event.getId()).orElseThrow();
        assertThat(recoveredEvent.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(recoveredEvent.getPublishedAt()).isNotNull();

        // Verify Kafka received message
        ConsumerRecord<String, String> record = pollSingleRecord(testConsumer, jobResponse.id().toString());
        assertThat(record).isNotNull();
        assertThat(record.key()).isEqualTo(jobResponse.id().toString());
    }

    @Test
    @DisplayName("Requirement 20.E: At-Least-Once delivery handles duplicate publication scenario")
    void shouldSupportDuplicatePublicationUnderAtLeastOnceSemantics() throws Exception {
        // Prepare an outbox event
        UUID jobId = UUID.randomUUID();
        JobSubmittedEvent submittedEvent = JobSubmittedEvent.builder()
                .eventId(UUID.randomUUID())
                .jobId(jobId)
                .tenantId("tenant-audit")
                .jobType("audit.log")
                .priority(JobPriority.LOW)
                .occurredAt(Instant.now())
                .correlationId("corr-duplicate-test")
                .payload("{\"action\": \"login\"}")
                .build();

        OutboxEvent outboxEvent = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("JOB")
                .aggregateId(jobId)
                .eventType(JobSubmittedEvent.EVENT_TYPE)
                .payload(objectMapper.writeValueAsString(submittedEvent))
                .status(OutboxStatus.PENDING)
                .build();
        outboxEventRepository.saveAndFlush(outboxEvent);

        // First publication
        outboxPublisher.publishPendingEvents();
        OutboxEvent firstPublish = outboxEventRepository.findById(outboxEvent.getId()).orElseThrow();
        assertThat(firstPublish.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);

        // Simulate crash right before DB update: reset status to PENDING
        firstPublish = OutboxEvent.builder()
                .id(outboxEvent.getId())
                .aggregateType(outboxEvent.getAggregateType())
                .aggregateId(outboxEvent.getAggregateId())
                .eventType(outboxEvent.getEventType())
                .payload(outboxEvent.getPayload())
                .status(OutboxStatus.PENDING)
                .attempts(1)
                .build();
        outboxEventRepository.saveAndFlush(firstPublish);

        // Second publication (simulating publisher restart picking up unconfirmed event)
        outboxPublisher.publishPendingEvents();

        // Consume matching records for this specific jobId from Kafka
        List<ConsumerRecord<String, String>> matchingRecords = new java.util.ArrayList<>();
        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline && matchingRecords.size() < 2) {
            ConsumerRecords<String, String> records = testConsumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, String> r : records) {
                if (r.key().equals(jobId.toString())) {
                    matchingRecords.add(r);
                }
            }
        }

        assertThat(matchingRecords).hasSize(2);

        // Both messages share the identical jobId and eventId, verifying at-least-once delivery contract
        ConsumerRecord<String, String> rec1 = matchingRecords.get(0);
        ConsumerRecord<String, String> rec2 = matchingRecords.get(1);
        assertThat(rec1.key()).isEqualTo(jobId.toString());
        assertThat(rec2.key()).isEqualTo(jobId.toString());

        JsonNode json1 = objectMapper.readTree(rec1.value());
        JsonNode json2 = objectMapper.readTree(rec2.value());
        assertThat(json1.get("eventId").asText()).isEqualTo(json2.get("eventId").asText());
    }

    private ConsumerRecord<String, String> pollSingleRecord(Consumer<String, String> consumer, String expectedKey) {
        long deadline = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < deadline) {
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, String> r : records) {
                if (expectedKey == null || r.key().equals(expectedKey)) {
                    return r;
                }
            }
        }
        return null;
    }
}
