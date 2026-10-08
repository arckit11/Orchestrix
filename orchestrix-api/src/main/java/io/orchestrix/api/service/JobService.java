package io.orchestrix.api.service;

import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.api.mapper.JobMapper;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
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
 * <p>All public methods use DTOs at the boundary. Entity access is restricted
 * to this service and the repository layer.</p>
 */
@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobRepository;
    private final JobMapper jobMapper;

    public JobService(JobRepository jobRepository, JobMapper jobMapper) {
        this.jobRepository = jobRepository;
        this.jobMapper = jobMapper;
    }

    /**
     * Creates a new job in CREATED state and persists it.
     *
     * @param request the validated job creation request
     * @return the full job response DTO
     */
    @Transactional
    public JobResponse createJob(CreateJobRequest request) {
        UUID jobId = UUID.randomUUID();

        Job job = jobMapper.toEntity(request, jobId);
        Job saved = jobRepository.save(job);

        log.info("Job created: id={}, type={}, tenant={}, priority={}",
                saved.getId(), saved.getType(), saved.getTenantId(), saved.getPriority());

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
     * Cancels a job if it is in a cancellable state.
     *
     * @param jobId the job UUID
     * @return the updated job response DTO
     * @throws ResourceNotFoundException if the job does not exist
     */
    @Transactional
    public JobResponse cancelJob(UUID jobId) {
        Job job = findJobOrThrow(jobId);
        job.cancel();
        Job saved = jobRepository.save(job);

        log.info("Job cancelled: id={}, previousStatus={}", saved.getId(), job.getStatus());

        return jobMapper.toResponse(saved);
    }

    private Job findJobOrThrow(UUID jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        String.format("Job not found: %s", jobId)));
    }
}
