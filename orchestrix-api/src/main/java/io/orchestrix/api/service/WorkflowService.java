package io.orchestrix.api.service;

import io.orchestrix.api.dto.CreateWorkflowRequest;
import io.orchestrix.api.dto.WorkflowResponse;
import io.orchestrix.api.dto.WorkflowSummaryResponse;
import io.orchestrix.api.mapper.JobMapper;
import io.orchestrix.common.error.ConflictException;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.common.util.CorrelationIdContext;
import io.orchestrix.core.dispatch.JobDispatcher;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.core.workflow.JobDependency;
import io.orchestrix.core.workflow.JobDependencyRepository;
import io.orchestrix.core.workflow.Workflow;
import io.orchestrix.core.workflow.WorkflowRepository;
import io.orchestrix.core.workflow.WorkflowStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Submits and cancels workflows. Root steps are dispatched at once; the worker scheduler
 * dispatches each later step after all of its dependencies have completed.
 */
@Service
public class WorkflowService {

    private final WorkflowRepository workflowRepository;
    private final JobDependencyRepository dependencyRepository;
    private final JobRepository jobRepository;
    private final JobDispatcher jobDispatcher;
    private final JobMapper jobMapper;

    public WorkflowService(WorkflowRepository workflowRepository, JobDependencyRepository dependencyRepository,
                           JobRepository jobRepository, JobDispatcher jobDispatcher, JobMapper jobMapper) {
        this.workflowRepository = workflowRepository;
        this.dependencyRepository = dependencyRepository;
        this.jobRepository = jobRepository;
        this.jobDispatcher = jobDispatcher;
        this.jobMapper = jobMapper;
    }

    @Transactional
    public WorkflowResponse create(CreateWorkflowRequest request) {
        validateGraph(request.steps());
        Workflow workflow = workflowRepository.save(
                new Workflow(UUID.randomUUID(), request.tenantId(), request.name()));

        String correlationId = CorrelationIdContext.getOrGenerate();
        Map<String, UUID> jobIds = new HashMap<>();
        for (CreateWorkflowRequest.Step step : request.steps()) {
            Job job = Job.builder()
                    .id(UUID.randomUUID())
                    .tenantId(request.tenantId())
                    .type(step.type())
                    .payload(jobMapper.serializePayload(step.payload()))
                    .priority(step.priority() != null ? step.priority() : JobPriority.NORMAL)
                    .maxAttempts(step.maxAttempts())
                    .correlationId(correlationId)
                    .workflowStep(workflow.getId(), step.name())
                    .build();
            boolean root = step.dependencies().isEmpty();
            if (root) {
                job.markDispatched(Instant.now());
            }
            Job saved = jobRepository.save(job);
            if (root) {
                jobDispatcher.enqueue(saved, JobSubmittedEvent.EVENT_TYPE);
            }
            jobIds.put(step.name(), saved.getId());
        }
        request.steps().forEach(step -> step.dependencies().forEach(dependency ->
                dependencyRepository.save(new JobDependency(jobIds.get(step.name()), jobIds.get(dependency)))));

        return toResponse(workflow);
    }

    @Transactional(readOnly = true)
    public WorkflowResponse get(UUID id) {
        return toResponse(find(id));
    }

    /** @param tenantId tenant to list, or null for all */
    @Transactional(readOnly = true)
    public Page<WorkflowSummaryResponse> list(String tenantId, Pageable pageable) {
        Page<Workflow> page = tenantId == null
                ? workflowRepository.findAll(pageable)
                : workflowRepository.findByTenantId(tenantId, pageable);
        Map<UUID, long[]> counts = new HashMap<>(); // workflow id -> {total, completed}
        if (page.hasContent()) {
            for (Object[] row : jobRepository.countStepsByWorkflow(page.map(Workflow::getId).getContent())) {
                long[] count = counts.computeIfAbsent((UUID) row[0], id -> new long[2]);
                count[0] += (long) row[2];
                if (row[1] == JobStatus.COMPLETED) {
                    count[1] += (long) row[2];
                }
            }
        }
        return page.map(w -> {
            long[] count = counts.getOrDefault(w.getId(), new long[2]);
            return new WorkflowSummaryResponse(w.getId(), w.getTenantId(), w.getName(), w.getStatus(),
                    w.getCreatedAt(), count[0], count[1]);
        });
    }

    @Transactional
    public WorkflowResponse cancel(UUID id) {
        Workflow workflow = find(id);
        if (workflow.getStatus() != WorkflowStatus.RUNNING) {
            throw new ConflictException(ErrorCode.RESOURCE_CONFLICT,
                    "Workflow " + id + " is already " + workflow.getStatus());
        }
        for (Job job : jobRepository.findByWorkflowId(id)) {
            if (job.getStatus().isCancellable()) {
                job.cancel();
            } else if (job.getStatus() == JobStatus.RETRYING) {
                // RETRYING can not be cancelled; failing it stops further attempts
                job.transitionTo(JobStatus.FAILED);
            }
        }
        workflow.finish(WorkflowStatus.CANCELLED);
        return toResponse(workflow);
    }

    private Workflow find(UUID id) {
        return workflowRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow not found: " + id));
    }

    private WorkflowResponse toResponse(Workflow workflow) {
        List<Job> jobs = jobRepository.findByWorkflowId(workflow.getId());
        Map<UUID, Job> byId = jobs.stream().collect(Collectors.toMap(Job::getId, Function.identity()));
        Map<UUID, List<String>> dependencies = dependencyRepository.findByJobIdIn(byId.keySet()).stream()
                .collect(Collectors.groupingBy(JobDependency::getJobId, Collectors.mapping(
                        d -> byId.get(d.getDependsOnJobId()).getStepName(), Collectors.toList())));
        List<WorkflowResponse.Step> steps = jobs.stream()
                .map(job -> new WorkflowResponse.Step(job.getStepName(), job.getId(), job.getStatus(),
                        dependencies.getOrDefault(job.getId(), List.of()).stream().sorted().toList()))
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .toList();
        return new WorkflowResponse(workflow.getId(), workflow.getTenantId(), workflow.getName(),
                workflow.getStatus(), workflow.getCreatedAt(), workflow.getUpdatedAt(), steps);
    }

    /** Rejects duplicate step names, unknown dependencies and cycles. */
    private static void validateGraph(List<CreateWorkflowRequest.Step> steps) {
        Set<String> names = new HashSet<>();
        for (var step : steps) {
            if (!names.add(step.name())) {
                throw invalid("Duplicate step name: " + step.name());
            }
        }
        for (var step : steps) {
            for (String dependency : step.dependencies()) {
                if (!names.contains(dependency)) {
                    throw invalid("Step " + step.name() + " depends on unknown step " + dependency);
                }
            }
        }
        // Repeatedly resolve steps whose dependencies are resolved; whatever is left forms a cycle
        Set<String> resolved = new HashSet<>();
        List<CreateWorkflowRequest.Step> remaining = new ArrayList<>(steps);
        while (!remaining.isEmpty()) {
            var ready = remaining.stream().filter(s -> resolved.containsAll(s.dependencies())).toList();
            if (ready.isEmpty()) {
                throw invalid("Workflow dependencies contain a cycle");
            }
            ready.forEach(s -> resolved.add(s.name()));
            remaining.removeAll(ready);
        }
    }

    private static OrchestrixException invalid(String message) {
        return new OrchestrixException(ErrorCode.INVALID_REQUEST, message);
    }
}
