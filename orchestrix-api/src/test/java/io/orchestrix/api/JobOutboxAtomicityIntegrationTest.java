package io.orchestrix.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.service.JobService;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests verifying the atomic transaction boundary between
 * domain Job persistence and Transactional Outbox persistence (Phase 3 Requirement 20.A).
 */
@SpringBootTest(properties = "orchestrix.outbox.publisher.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobOutboxAtomicityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JobService jobService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("Successful job creation atomically writes exactly 1 Job and 1 OutboxEvent")
    void shouldAtomicallyPersistJobAndOutboxEventOnCreation() throws Exception {
        CreateJobRequest request = new CreateJobRequest(
                "tenant-alpha",
                "payment.process",
                objectMapper.readTree("{\"amount\": 99.95, \"currency\": \"USD\"}"),
                JobPriority.HIGH,
                null
        );

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Correlation-Id", "corr-test-12345")
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("CREATED"));

        // Verify exactly 1 job in database
        assertThat(jobRepository.count()).isEqualTo(1L);
        Job persistedJob = jobRepository.findAll().getFirst();
        assertThat(persistedJob.getTenantId()).isEqualTo("tenant-alpha");
        assertThat(persistedJob.getStatus()).isEqualTo(JobStatus.CREATED);

        // Verify exactly 1 outbox event in database persisted in same transaction
        assertThat(outboxEventRepository.count()).isEqualTo(1L);
        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        OutboxEvent outboxEvent = outboxEvents.getFirst();

        assertThat(outboxEvent.getAggregateType()).isEqualTo("JOB");
        assertThat(outboxEvent.getAggregateId()).isEqualTo(persistedJob.getId());
        assertThat(outboxEvent.getEventType()).isEqualTo("JOB_SUBMITTED");
        assertThat(outboxEvent.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outboxEvent.getAttempts()).isZero();
        assertThat(outboxEvent.getPublishedAt()).isNull();

        // Verify JSON payload inside outbox event
        JsonNode payloadJson = objectMapper.readTree(outboxEvent.getPayload());
        assertThat(payloadJson.get("jobId").asText()).isEqualTo(persistedJob.getId().toString());
        assertThat(payloadJson.get("eventType").asText()).isEqualTo("JOB_SUBMITTED");
        assertThat(payloadJson.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(payloadJson.get("tenantId").asText()).isEqualTo("tenant-alpha");
        assertThat(payloadJson.get("jobType").asText()).isEqualTo("payment.process");
        assertThat(payloadJson.get("priority").asText()).isEqualTo("HIGH");
        assertThat(payloadJson.get("correlationId").asText()).isEqualTo("corr-test-12345");
    }

    @Test
    @DisplayName("Transaction rollback rolls back BOTH Job and OutboxEvent leaving zero partial state")
    void shouldRollbackBothJobAndOutboxEventWhenTransactionFails() {
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        CreateJobRequest request = new CreateJobRequest(
                "tenant-rollback",
                "inventory.deduct",
                objectMapper.createObjectNode().put("sku", "ITEM-99"),
                JobPriority.NORMAL,
                null
        );

        assertThatThrownBy(() -> txTemplate.execute(status -> {
            // Service creates job and outbox event inside this transaction
            jobService.createJob(request);

            // Verify they exist within the uncommitted transaction
            assertThat(jobRepository.count()).isEqualTo(1L);
            assertThat(outboxEventRepository.count()).isEqualTo(1L);

            // Simulate business error, constraint crash, or failure before commit
            throw new RuntimeException("Simulated catastrophic crash during business transaction");
        })).isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Simulated catastrophic crash");

        // Verify after rollback: 0 jobs and 0 outbox events exist
        assertThat(jobRepository.count()).isZero();
        assertThat(outboxEventRepository.count()).isZero();
    }
}
