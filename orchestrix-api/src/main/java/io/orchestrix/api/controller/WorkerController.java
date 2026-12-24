package io.orchestrix.api.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.execution.WorkerRegistry;
import io.orchestrix.core.repository.JobRepository;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/workers")
@Tag(name = "Workers", description = "The worker fleet, and the crash demonstration")
public class WorkerController {

    /** Workers report every second, so this is several reports missed. */
    private static final long SILENT_MEANS_DOWN_MS = 4_000;

    /** A job a worker is running. {@code documentId} and {@code page} are set for document jobs. */
    public record Task(UUID jobId, String type, UUID documentId, Integer page) {
    }

    public record Worker(String id, Instant startedAt, boolean alive, long silentMillis, List<Task> running) {
    }

    private final WorkerRegistry registry;
    private final JobRepository jobs;
    private final ObjectMapper objectMapper;
    private final boolean demo;

    public WorkerController(WorkerRegistry registry, JobRepository jobs, ObjectMapper objectMapper,
                            @Value("${orchestrix.demo.enabled:false}") boolean demo) {
        this.registry = registry;
        this.jobs = jobs;
        this.objectMapper = objectMapper;
        this.demo = demo;
    }

    /** Tenant keys see every worker, but only their own tenant's jobs on them. */
    @GetMapping
    public List<Worker> list(@AuthenticationPrincipal ApiPrincipal principal) {
        String tenant = TenantAccess.scope(principal, null);
        Map<String, List<Task>> running = jobs.findByStatus(JobStatus.RUNNING).stream()
                .filter(job -> tenant == null || tenant.equals(job.getTenantId()))
                .filter(job -> Objects.nonNull(job.getWorkerId()))
                .collect(Collectors.groupingBy(Job::getWorkerId, Collectors.mapping(this::task, Collectors.toList())));
        return registry.list().stream()
                .map(w -> new Worker(w.id(), w.startedAt(), w.silentMillis() < SILENT_MEANS_DOWN_MS,
                        w.silentMillis(), running.getOrDefault(w.id(), List.of())))
                .toList();
    }

    @PostMapping("/{id}/crash")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void crash(@PathVariable String id) {
        if (!demo) {
            throw new OrchestrixException(ErrorCode.FORBIDDEN,
                    "Crashing workers is only possible with ORCHESTRIX_DEMO_ENABLED=true");
        }
        if (!registry.requestCrash(id)) {
            throw new ResourceNotFoundException("Worker not found: " + id);
        }
    }

    private Task task(Job job) {
        try {
            JsonNode payload = objectMapper.readTree(job.getPayload());
            String documentId = payload.path("documentId").asText(null);
            if (documentId != null && job.getType().startsWith("document.")) {
                return new Task(job.getId(), job.getType(), UUID.fromString(documentId),
                        payload.has("page") ? payload.path("page").asInt() : null);
            }
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // Someone submitted a document job by hand with an odd payload; show it as an ordinary job
        }
        return new Task(job.getId(), job.getType(), null, null);
    }
}
