package io.orchestrix.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.TransitionJobRequest;
import io.orchestrix.api.service.JobService;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.core.domain.InvalidStateTransitionException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JobConcurrencyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JobService jobService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private io.orchestrix.core.outbox.OutboxEventRepository outboxEventRepository;

    @BeforeEach
    void setUp() {
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
    }

    @Test
    @DisplayName("8D. Two separate persistence contexts: Context B fails with OptimisticLockingFailureException on stale update")
    void shouldFailStaleUpdateInSeparatePersistenceContexts() {
        // Create initial job in QUEUED status
        Job job = Job.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-1")
                .type("data.sync")
                .payload("{\"records\":1000}")
                .status(JobStatus.QUEUED)
                .priority(JobPriority.HIGH)
                .build();
        Job saved = jobRepository.saveAndFlush(job);
        UUID jobId = saved.getId();
        Long initialVersion = saved.getVersion();

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);

        // Context A loads entity
        Job contextAJob = txTemplate.execute(status -> jobRepository.findById(jobId).orElseThrow());
        assertThat(contextAJob.getVersion()).isEqualTo(initialVersion);

        // Context B loads entity
        Job contextBJob = txTemplate.execute(status -> jobRepository.findById(jobId).orElseThrow());
        assertThat(contextBJob.getVersion()).isEqualTo(initialVersion);

        // Context A updates QUEUED -> RUNNING and commits
        txTemplate.executeWithoutResult(status -> {
            contextAJob.transitionTo(JobStatus.RUNNING);
            jobRepository.saveAndFlush(contextAJob);
        });

        // Verify version incremented in DB
        Job updatedInDb = jobRepository.findById(jobId).orElseThrow();
        assertThat(updatedInDb.getVersion()).isEqualTo(initialVersion + 1);
        assertThat(updatedInDb.getStatus()).isEqualTo(JobStatus.RUNNING);

        // Context B attempts to update using stale version; must fail with OptimisticLockingFailureException
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            contextBJob.transitionTo(JobStatus.CANCELLED);
            jobRepository.saveAndFlush(contextBJob);
        })).isInstanceOf(OptimisticLockingFailureException.class);

        // Final verification: database still reflects Context A's state and version
        Job finalJob = jobRepository.findById(jobId).orElseThrow();
        assertThat(finalJob.getStatus()).isEqualTo(JobStatus.RUNNING);
        assertThat(finalJob.getVersion()).isEqualTo(initialVersion + 1);
    }

    @Test
    @DisplayName("8E. Multi-threaded race condition: Exactly one thread succeeds, the other receives concurrency failure")
    void shouldHandleRealConcurrentTransitionsDeterministically() throws Exception {
        // Create initial job in QUEUED status
        Job job = Job.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-concurrency")
                .type("payment.batch")
                .payload("{\"batchId\":\"batch-99\"}")
                .status(JobStatus.QUEUED)
                .priority(JobPriority.CRITICAL)
                .build();
        Job saved = jobRepository.saveAndFlush(job);
        UUID jobId = saved.getId();
        Long initialVersion = saved.getVersion();

        int numberOfThreads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(numberOfThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(numberOfThreads);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        List<Throwable> exceptions = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < numberOfThreads; i++) {
            executor.submit(() -> {
                try {
                    // Await simultaneous start trigger
                    startGate.await();
                    jobService.transitionJob(jobId, JobStatus.RUNNING);
                    successCount.incrementAndGet();
                } catch (OptimisticLockingFailureException e) {
                    conflictCount.incrementAndGet();
                    exceptions.add(e);
                } catch (Exception e) {
                    exceptions.add(e);
                } finally {
                    endGate.countDown();
                }
            });
        }

        // Release all threads simultaneously
        startGate.countDown();
        boolean completed = endGate.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(successCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(1);
        assertThat(exceptions).hasSize(1);
        assertThat(exceptions.get(0)).isInstanceOf(OptimisticLockingFailureException.class);

        // Verify final state in database: status changed to RUNNING and version incremented by exactly 1
        Job finalJob = jobRepository.findById(jobId).orElseThrow();
        assertThat(finalJob.getStatus()).isEqualTo(JobStatus.RUNNING);
        assertThat(finalJob.getVersion()).isEqualTo(initialVersion + 1);
    }

    @Test
    @DisplayName("8C. REST API: Concurrent HTTP requests return 200 OK for winner and 409 Conflict for loser")
    void shouldHandleConcurrentApiRequestsWithHttp409Conflict() throws Exception {
        Job job = Job.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-http")
                .type("order.fulfill")
                .payload("{\"orderId\":\"ord-456\"}")
                .status(JobStatus.QUEUED)
                .priority(JobPriority.NORMAL)
                .build();
        Job saved = jobRepository.saveAndFlush(job);
        UUID jobId = saved.getId();

        int numberOfThreads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(numberOfThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(numberOfThreads);

        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());
        TransitionJobRequest request = new TransitionJobRequest(JobStatus.RUNNING);
        String requestJson = objectMapper.writeValueAsString(request);

        for (int i = 0; i < numberOfThreads; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    MvcResult result = mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(requestJson))
                            .andReturn();
                    statusCodes.add(result.getResponse().getStatus());
                } catch (Exception e) {
                    // unexpected error
                } finally {
                    endGate.countDown();
                }
            });
        }

        startGate.countDown();
        boolean completed = endGate.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(statusCodes).containsExactlyInAnyOrder(200, 409);

        // Verify database state
        Job finalJob = jobRepository.findById(jobId).orElseThrow();
        assertThat(finalJob.getStatus()).isEqualTo(JobStatus.RUNNING);
        assertThat(finalJob.getVersion()).isEqualTo(1L);
    }

    @Test
    @DisplayName("API State Machine: Valid lifecycle transitions and invalid transition rejection")
    void shouldExecuteValidTransitionsAndRejectIllegalTransitionsViaApi() throws Exception {
        // Create job (starts in CREATED)
        CreateJobRequest createReq = new CreateJobRequest(
                "tenant-lifecycle",
                "invoice.generate",
                Map.of("invId", 101),
                JobPriority.NORMAL,
                null
        );

        MvcResult createResult = mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn();

        UUID jobId = UUID.fromString(objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText());

        // 1. CREATED -> QUEUED (200 OK)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.QUEUED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.version").value(1));

        // 2. QUEUED -> RUNNING (200 OK)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.RUNNING))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.version").value(2));

        // 3. RUNNING -> RETRYING (200 OK)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.RETRYING))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETRYING"))
                .andExpect(jsonPath("$.version").value(3));

        // 4. RETRYING -> FAILED (200 OK)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.FAILED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.version").value(4));

        // 5. FAILED -> RETRYING (200 OK)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.RETRYING))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETRYING"))
                .andExpect(jsonPath("$.version").value(5));

        // 6. RETRYING -> DEAD_LETTER (200 OK - terminal)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.DEAD_LETTER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEAD_LETTER"))
                .andExpect(jsonPath("$.version").value(6));

        // 7. DEAD_LETTER -> QUEUED (Illegal - 409 Conflict)
        mockMvc.perform(post("/api/v1/jobs/{id}/transition", jobId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TransitionJobRequest(JobStatus.QUEUED))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Cannot transition job")));
    }
}
