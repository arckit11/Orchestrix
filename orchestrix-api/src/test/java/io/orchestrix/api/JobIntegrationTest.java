package io.orchestrix.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private io.orchestrix.core.outbox.OutboxEventRepository outboxEventRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
    }

    @Nested
    @DisplayName("Job Creation and Retrieval")
    class CreationAndRetrieval {

        @Test
        @DisplayName("POST /api/v1/jobs persists job to PostgreSQL with JSONB and returns 201")
        void shouldCreateAndPersistJob() throws Exception {
            CreateJobRequest request = new CreateJobRequest(
                    "tenant-alpha",
                    "payment.process",
                    Map.of("accountId", "acc-123", "amount", 5000),
                    JobPriority.HIGH,
                    Instant.now().plusSeconds(300)
            );

            MvcResult result = mockMvc.perform(post("/api/v1/jobs")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").isNotEmpty())
                    .andExpect(jsonPath("$.tenantId").value("tenant-alpha"))
                    .andExpect(jsonPath("$.type").value("payment.process"))
                    .andExpect(jsonPath("$.status").value("CREATED"))
                    .andExpect(jsonPath("$.priority").value("HIGH"))
                    .andExpect(jsonPath("$.version").value(0))
                    .andExpect(jsonPath("$.payload.accountId").value("acc-123"))
                    .andExpect(jsonPath("$.payload.amount").value(5000))
                    .andReturn();

            String responseString = result.getResponse().getContentAsString();
            UUID jobId = UUID.fromString(objectMapper.readTree(responseString).get("id").asText());

            // Verify persistence in PostgreSQL
            Job saved = jobRepository.findById(jobId).orElseThrow();
            assertThat(saved.getTenantId()).isEqualTo("tenant-alpha");
            assertThat(saved.getType()).isEqualTo("payment.process");
            assertThat(saved.getStatus()).isEqualTo(JobStatus.CREATED);
            assertThat(saved.getPriority()).isEqualTo(JobPriority.HIGH);
            assertThat(saved.getVersion()).isEqualTo(0L);

            // Verify GET /api/v1/jobs/{id}
            mockMvc.perform(get("/api/v1/jobs/{id}", jobId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(jobId.toString()))
                    .andExpect(jsonPath("$.tenantId").value("tenant-alpha"))
                    .andExpect(jsonPath("$.payload.accountId").value("acc-123"));
        }
    }

    @Nested
    @DisplayName("Pagination and Filtering")
    class PaginationAndFiltering {

        @Test
        @DisplayName("GET /api/v1/jobs should paginate and filter by status, priority, and type")
        void shouldFilterAndPaginateJobs() throws Exception {
            // Seed jobs
            createJobDirectly("tenant-1", "email.send", JobStatus.CREATED, JobPriority.NORMAL);
            createJobDirectly("tenant-1", "email.send", JobStatus.CREATED, JobPriority.HIGH);
            createJobDirectly("tenant-1", "pdf.export", JobStatus.RUNNING, JobPriority.NORMAL);
            createJobDirectly("tenant-2", "email.send", JobStatus.RUNNING, JobPriority.HIGH);
            createJobDirectly("tenant-2", "pdf.export", JobStatus.COMPLETED, JobPriority.CRITICAL);

            // 1. Pagination: size 2
            mockMvc.perform(get("/api/v1/jobs?page=0&size=2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.number").value(0));

            // 2. Filter by status: CREATED
            mockMvc.perform(get("/api/v1/jobs?status=CREATED"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.totalElements").value(2));

            // 3. Filter by priority: HIGH
            mockMvc.perform(get("/api/v1/jobs?priority=HIGH"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.totalElements").value(2));

            // 4. Filter by type: pdf.export
            mockMvc.perform(get("/api/v1/jobs?type=pdf.export"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.totalElements").value(2));

            // 5. Combined filter: status=CREATED, priority=HIGH, type=email.send
            mockMvc.perform(get("/api/v1/jobs?status=CREATED&priority=HIGH&type=email.send"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(1)))
                    .andExpect(jsonPath("$.content[0].type").value("email.send"))
                    .andExpect(jsonPath("$.content[0].priority").value("HIGH"))
                    .andExpect(jsonPath("$.content[0].status").value("CREATED"));

            // 6. Filter by tenantId
            mockMvc.perform(get("/api/v1/jobs?tenantId=tenant-2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.totalElements").value(2));
        }
    }

    @Nested
    @DisplayName("Job Cancellation")
    class Cancellation {

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel cancels CREATED job successfully")
        void shouldCancelCreatedJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.CREATED, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(job.getId().toString()))
                    .andExpect(jsonPath("$.status").value("CANCELLED"));

            Job updated = jobRepository.findById(job.getId()).orElseThrow();
            assertThat(updated.getStatus()).isEqualTo(JobStatus.CANCELLED);
        }

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel cancels RUNNING job successfully")
        void shouldCancelRunningJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.RUNNING, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(job.getId().toString()))
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel returns 409 Conflict when job is COMPLETED")
        void shouldFailCancellationForCompletedJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.COMPLETED, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()))
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Cannot cancel job")));
        }

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel returns 409 Conflict when job is FAILED")
        void shouldFailCancellationForFailedJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.FAILED, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()));
        }

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel returns 409 Conflict when job is DEAD_LETTER")
        void shouldFailCancellationForDeadLetterJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.DEAD_LETTER, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()));
        }

        @Test
        @DisplayName("POST /api/v1/jobs/{id}/cancel returns 409 Conflict when job is already CANCELLED")
        void shouldFailCancellationForAlreadyCancelledJob() throws Exception {
            Job job = createJobDirectly("tenant-1", "task.run", JobStatus.CANCELLED, JobPriority.NORMAL);

            mockMvc.perform(post("/api/v1/jobs/{id}/cancel", job.getId()))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()));
        }
    }

    @Nested
    @DisplayName("Optimistic Locking")
    class OptimisticLocking {

        @Test
        @DisplayName("Optimistic locking throws OptimisticLockingFailureException when concurrent update occurs")
        void shouldDetectOptimisticLockingConflict() {
            Job initialJob = createJobDirectly("tenant-1", "batch.calc", JobStatus.CREATED, JobPriority.NORMAL);
            UUID jobId = initialJob.getId();

            TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

            // Load entity in first context
            Job entity1 = txTemplate.execute(status -> jobRepository.findById(jobId).orElseThrow());

            // Concurrently modify and persist entity in second context (increments version)
            txTemplate.executeWithoutResult(status -> {
                Job entity2 = jobRepository.findById(jobId).orElseThrow();
                entity2.transitionTo(JobStatus.QUEUED);
                jobRepository.saveAndFlush(entity2);
            });

            // Attempting to save entity1 (with stale version) in a new transaction should trigger optimistic locking conflict
            assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                entity1.transitionTo(JobStatus.CANCELLED);
                jobRepository.saveAndFlush(entity1);
            })).isInstanceOf(OptimisticLockingFailureException.class);
        }
    }

    private Job createJobDirectly(String tenantId, String type, JobStatus status, JobPriority priority) {
        Job job = Job.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .type(type)
                .payload("{\"key\":\"value\"}")
                .status(status)
                .priority(priority)
                .build();
        return jobRepository.save(job);
    }
}
