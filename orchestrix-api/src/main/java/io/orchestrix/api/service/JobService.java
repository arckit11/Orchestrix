package io.orchestrix.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.api.mapper.JobMapper;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.common.util.CorrelationIdContext;
import io.orchestrix.core.domain.InvalidStateTransitionException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.core.repository.JobSpecifications;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Application service coordinating job lifecycle operations.
 *
 * <p>Transaction Boundary Design:
 * Write operations ({@link #createJob}, {@link #transitionJob}, and {@link #cancelJob})
 * are encapsulated within a {@link Transactional} boundary to guarantee atomicity.
 * In {@link #createJob}, the {@link Job} entity and its corresponding {@link OutboxEvent}
 * are persisted inside the SAME database transaction to satisfy the Transactional Outbox Pattern.</p>
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final JobMapper jobMapper;
    private final ObjectMapper objectMapper;

    public JobService(JobRepository jobRepository,
                      OutboxEventRepository outboxEventRepository,
                      JobMapper jobMapper,
                      ObjectMapper objectMapper) {
        this.jobRepository = jobRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.jobMapper = jobMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * Creates a new job in CREATED state and atomically creates a PENDING outbox event.
     *
     * @param request the validated job creation request
     * @return the full job response DTO
     */
    @Transactional
    public JobResponse createJob(CreateJobRequest request) {
        UUID jobId = UUID.randomUUID();

        Job job = jobMapper.toEntity(request, jobId);
        Job saved = jobRepository.save(job);

        // Atomically record Transactional Outbox event in the same database transaction
        String correlationId = CorrelationIdContext.getOrGenerate();
        JobSubmittedEvent event = JobSubmittedEvent.fromJob(saved, correlationId);
        String eventPayload;
        try {
            eventPayload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JobSubmittedEvent payload for job " + saved.getId(), e);
        }

        OutboxEvent outboxEvent = OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("JOB")
                .aggregateId(saved.getId())
                .eventType(JobSubmittedEvent.EVENT_TYPE)
                .payload(eventPayload)
                .status(OutboxStatus.PENDING)
                .build();

        outboxEventRepository.save(outboxEvent);

        log.info("Job created with outbox event: id={}, type={}, tenant={}, priority={}, version={}, outboxEventId={}",
                saved.getId(), saved.getType(), saved.getTenantId(), saved.getPriority(), saved.getVersion(), outboxEvent.getId());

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
