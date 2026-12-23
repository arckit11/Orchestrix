package io.orchestrix.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.api.mapper.JobMapper;
import io.orchestrix.common.error.ConflictException;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.common.util.CorrelationIdContext;
import io.orchestrix.core.dispatch.JobDispatcher;
import io.orchestrix.core.domain.InvalidStateTransitionException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.core.repository.JobSpecifications;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service coordinating job lifecycle operations.
 *
 * <p>Transaction Boundary Design:
 * Write operations ({@link #createJob}, {@link #transitionJob}, and {@link #cancelJob})
 * are encapsulated within a {@link Transactional} boundary to guarantee atomicity.
 * In {@link #createJob}, the {@link Job} entity and its corresponding outbox event
 * are persisted inside the SAME database transaction to satisfy the Transactional Outbox Pattern.</p>
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobRepository;
    private final JobDispatcher jobDispatcher;
    private final JobMapper jobMapper;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final Counter submitted;

    public JobService(JobRepository jobRepository,
                      JobDispatcher jobDispatcher,
                      JobMapper jobMapper,
                      ObjectMapper objectMapper,
                      PlatformTransactionManager transactionManager,
                      MeterRegistry meterRegistry) {
        this.jobRepository = jobRepository;
        this.jobDispatcher = jobDispatcher;
        this.jobMapper = jobMapper;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
        this.submitted = meterRegistry.counter("orchestrix.jobs.submitted");
    }

    /** Result of an idempotent submission: {@code created} is false for a replayed request. */
    public record Submission(JobResponse job, boolean created) {
    }

    /**
     * Creates a new job in CREATED state. Unless it is scheduled for later, a PENDING outbox
     * event is written in the same transaction.
     *
     * @param request the validated job creation request
     * @return the full job response DTO
     */
    @Transactional
    public JobResponse createJob(CreateJobRequest request) {
        return persist(request, null, null);
    }

    /**
     * Creates a job at most once per tenant and idempotency key. The unique index on
     * {@code (tenant_id, idempotency_key)} settles concurrent submissions.
     *
     * @throws ConflictException if the key was already used for a different request
     */
    public Submission submitJob(CreateJobRequest request, String idempotencyKey) {
        String hash = hash(request);
        Optional<Submission> replay = findSubmission(request.tenantId(), idempotencyKey, hash);
        if (replay.isPresent()) {
            return replay.get();
        }
        try {
            return new Submission(transaction.execute(status -> persist(request, idempotencyKey, hash)), true);
        } catch (DataIntegrityViolationException e) {
            return findSubmission(request.tenantId(), idempotencyKey, hash).orElseThrow(() -> e);
        }
    }

    private Optional<Submission> findSubmission(String tenantId, String idempotencyKey, String hash) {
        return jobRepository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey).map(job -> {
            if (!hash.equals(job.getRequestHash())) {
                throw new ConflictException(ErrorCode.IDEMPOTENCY_CONFLICT,
                        "Idempotency-Key was already used for a different request");
            }
            return new Submission(jobMapper.toResponse(job), false);
        });
    }

    private String hash(CreateJobRequest request) {
        try {
            byte[] canonical = objectMapper.writer()
                    .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsBytes(Arrays.asList(request.type(), request.payload(), request.effectivePriority(),
                            request.scheduledAt(), request.maxAttempts()));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Failed to hash job request", e);
        }
    }

    private JobResponse persist(CreateJobRequest request, String idempotencyKey, String requestHash) {
        Job job = jobMapper.toBuilder(request, UUID.randomUUID())
                .idempotency(idempotencyKey, requestHash)
                .correlationId(CorrelationIdContext.getOrGenerate())
                .build();

        // Delayed jobs are dispatched by the worker scheduler once they are due
        Instant now = Instant.now();
        boolean dueNow = job.getScheduledAt() == null || !job.getScheduledAt().isAfter(now);
        if (dueNow) {
            job.markDispatched(now);
        }

        Job saved = jobRepository.save(job);
        if (dueNow) {
            jobDispatcher.enqueue(saved, JobSubmittedEvent.EVENT_TYPE);
        }
        submitted.increment();

        log.info("Job created: id={}, type={}, tenant={}, priority={}, dueNow={}",
                saved.getId(), saved.getType(), saved.getTenantId(), saved.getPriority(), dueNow);

        return jobMapper.toResponse(saved);
    }

    /**
     * Retrieves a single job by its unique identifier.
     *
     * @param jobId the job UUID
     * @return the full job response DTO
     * @throws ResourceNotFoundException if the job does not exist
     */
    @Transactional(readOnly = true)
    public JobResponse getJob(UUID jobId) {
        Job job = findJobOrThrow(jobId);
        return jobMapper.toResponse(job);
    }

    /**
     * Lists jobs with optional filtering and pagination.
     *
     * @param status   optional status filter
     * @param priority optional priority filter
     * @param type     optional type filter
     * @param tenantId optional tenant filter
     * @param pageable pagination and sorting parameters
     * @return paginated job summaries
     */
    @Transactional(readOnly = true)
    public Page<JobSummaryResponse> listJobs(JobStatus status, JobPriority priority,
                                              String type, String tenantId,
                                              Pageable pageable) {
        Specification<Job> spec = Specification.where(null);

        if (status != null) {
            spec = spec.and(JobSpecifications.hasStatus(status));
        }
        if (priority != null) {
            spec = spec.and(JobSpecifications.hasPriority(priority));
        }
        if (type != null && !type.isBlank()) {
            spec = spec.and(JobSpecifications.hasType(type));
        }
        if (tenantId != null && !tenantId.isBlank()) {
            spec = spec.and(JobSpecifications.hasTenantId(tenantId));
        }

        return jobRepository.findAll(spec, pageable)
                .map(jobMapper::toSummary);
    }

    /**
     * Transitions a job to a target state, enforcing state machine invariants and optimistic locking.
     *
     * @param jobId        the job UUID
     * @param targetStatus the desired target status
     * @return the updated job response DTO
     * @throws ResourceNotFoundException       if the job does not exist
     * @throws InvalidStateTransitionException if the transition is illegal
     */
    @Transactional
    public JobResponse transitionJob(UUID jobId, JobStatus targetStatus) {
        Job job = findJobOrThrow(jobId);
        JobStatus previousStatus = job.getStatus();
        Long initialVersion = job.getVersion();

        job.transitionTo(targetStatus);
        if (targetStatus == JobStatus.QUEUED) {
            // QUEUED means "on the queue", so a manual transition has to publish an event too
            job.markDispatched(Instant.now());
            jobDispatcher.enqueue(job, JobSubmittedEvent.EVENT_TYPE);
        }
        Job saved = jobRepository.saveAndFlush(job);

        log.info("Job transition successful: id={}, previousStatus={}, targetStatus={}, initialVersion={}, newVersion={}",
                saved.getId(), previousStatus, saved.getStatus(), initialVersion, saved.getVersion());

        return jobMapper.toResponse(saved);
    }

    /**
     * Cancels a job if it is in a cancellable state.
     *
     * @param jobId the job UUID
     * @return the updated job response DTO
     * @throws ResourceNotFoundException       if the job does not exist
     * @throws InvalidStateTransitionException if the job cannot be cancelled from its current state
     */
    @Transactional
    public JobResponse cancelJob(UUID jobId) {
        return transitionJob(jobId, JobStatus.CANCELLED);
    }

    private Job findJobOrThrow(UUID jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        String.format("Job not found: %s", jobId)));
    }
}
