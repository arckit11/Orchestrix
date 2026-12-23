package io.orchestrix.api.service;

import io.orchestrix.api.dto.CreateScheduleRequest;
import io.orchestrix.api.dto.ScheduleResponse;
import io.orchestrix.api.mapper.JobMapper;
import io.orchestrix.common.error.ConflictException;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.schedule.JobSchedule;
import io.orchestrix.core.schedule.JobScheduleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.util.List;
import java.util.UUID;

/** Manages cron schedules. The worker scheduler creates a job each time one is due. */
@Service
public class ScheduleService {

    private final JobScheduleRepository repository;
    private final JobMapper jobMapper;

    public ScheduleService(JobScheduleRepository repository, JobMapper jobMapper) {
        this.repository = repository;
        this.jobMapper = jobMapper;
    }

    @Transactional
    public ScheduleResponse create(CreateScheduleRequest request) {
        if (repository.existsByTenantIdAndName(request.tenantId(), request.name())) {
            throw new ConflictException(ErrorCode.RESOURCE_CONFLICT, "A schedule named " + request.name() + " already exists");
        }
        JobSchedule schedule;
        try {
            schedule = new JobSchedule(UUID.randomUUID(), request.tenantId(), request.name(), request.type(),
                    jobMapper.serializePayload(request.payload()),
                    request.priority() != null ? request.priority() : JobPriority.NORMAL,
                    request.cron(), request.timeZone() != null ? request.timeZone() : "UTC",
                    request.maxAttempts() != null ? request.maxAttempts() : Job.DEFAULT_MAX_ATTEMPTS);
        } catch (IllegalArgumentException | DateTimeException e) {
            throw new OrchestrixException(ErrorCode.INVALID_REQUEST, "Invalid schedule: " + e.getMessage(), e);
        }
        return toResponse(repository.save(schedule));
    }

    /** @param tenantId tenant to list, or null for all */
    @Transactional(readOnly = true)
    public List<ScheduleResponse> list(String tenantId) {
        var schedules = tenantId == null ? repository.findAll() : repository.findByTenantIdOrderByName(tenantId);
        return schedules.stream().map(ScheduleService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ScheduleResponse get(UUID id) {
        return toResponse(find(id));
    }

    @Transactional
    public ScheduleResponse setEnabled(UUID id, boolean enabled) {
        JobSchedule schedule = find(id);
        if (enabled) {
            schedule.resume();
        } else {
            schedule.pause();
        }
        return toResponse(schedule);
    }

    @Transactional
    public void delete(UUID id) {
        repository.delete(find(id));
    }

    private JobSchedule find(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found: " + id));
    }

    private static ScheduleResponse toResponse(JobSchedule s) {
        return new ScheduleResponse(s.getId(), s.getTenantId(), s.getName(), s.getJobType(), s.getPriority(),
                s.getCronExpression(), s.getTimeZone(), s.getMaxAttempts(), s.isEnabled(),
                s.getNextFireAt(), s.getLastFiredAt(), s.getCreatedAt());
    }
}
