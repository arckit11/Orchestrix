package io.orchestrix.api.controller;

import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.api.dto.TransitionJobRequest;
import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.api.service.JobService;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.ErrorResponse;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * REST controller for job lifecycle and state transition management.
 */
@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs", description = "Job submission, query, state machine transitions, and concurrency management")
public class JobController {

    private static final Logger log = LoggerFactory.getLogger(JobController.class);

    private final JobService jobService;

    public JobController(JobService jobService) {
        this.jobService = jobService;
    }

    @PostMapping
    @Operation(summary = "Create a new job", description = "Accepts a job definition, validates it, persists it in CREATED state, and returns the full job response.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Job created successfully"),
            @ApiResponse(responseCode = "400", description = "Validation error",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<JobResponse> createJob(
            @Valid @RequestBody CreateJobRequest request,
            @Parameter(description = "Repeating a request with the same key returns the original job")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal ApiPrincipal principal
    ) {
        log.debug("Received job creation request: type={}, tenant={}", request.type(), request.tenantId());
        TenantAccess.requireOwnTenant(principal, request.tenantId());
        if (idempotencyKey == null) {
            return ResponseEntity.status(HttpStatus.CREATED).body(jobService.createJob(request));
        }
        if (idempotencyKey.isBlank() || idempotencyKey.length() > 255) {
            throw new OrchestrixException(ErrorCode.INVALID_REQUEST, "Idempotency-Key must be 1 to 255 characters");
        }
        JobService.Submission submission = jobService.submitJob(request, idempotencyKey);
        return ResponseEntity.status(submission.created() ? HttpStatus.CREATED : HttpStatus.OK).body(submission.job());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get job by ID", description = "Retrieves the full detail of a single job by its UUID.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job found"),
            @ApiResponse(responseCode = "404", description = "Job not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<JobResponse> getJob(@PathVariable UUID id,
                                              @AuthenticationPrincipal ApiPrincipal principal) {
        JobResponse response = jobService.getJob(id);
        TenantAccess.requireVisible(principal, response.tenantId(), "Job not found: " + id);
        return ResponseEntity.ok(response);
    }

    @GetMapping
    @Operation(summary = "List jobs", description = "Returns a paginated list of job summaries with optional filtering by status, priority, type, and tenant.")
    @ApiResponse(responseCode = "200", description = "Paginated job list")
    public ResponseEntity<Page<JobSummaryResponse>> listJobs(
            @Parameter(description = "Filter by job status") @RequestParam(required = false) JobStatus status,
            @Parameter(description = "Filter by job priority") @RequestParam(required = false) JobPriority priority,
            @Parameter(description = "Filter by job type") @RequestParam(required = false) String type,
            @Parameter(description = "Filter by tenant ID") @RequestParam(required = false) String tenantId,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
            @AuthenticationPrincipal ApiPrincipal principal
    ) {
        Page<JobSummaryResponse> page = jobService.listJobs(status, priority, type,
                TenantAccess.scope(principal, tenantId), pageable);
        return ResponseEntity.ok(page);
    }

    @PostMapping("/{id}/transition")
    @Operation(
            summary = "Transition job state",
            description = "Transitions a job to a valid target status according to the state machine rules. " +
                    "Enforces optimistic concurrency control; concurrent conflicting modifications yield 409 Conflict. " +
                    "Requires the admin API key."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job transitioned successfully"),
            @ApiResponse(responseCode = "400", description = "Invalid request payload",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Job not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Illegal state transition or concurrent update conflict",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<JobResponse> transitionJob(
            @PathVariable UUID id,
            @Valid @RequestBody TransitionJobRequest request
    ) {
        log.info("Received transition request: id={}, targetStatus={}", id, request.targetStatus());
        JobResponse response = jobService.transitionJob(id, request.targetStatus());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/{id}/cancel")
    @Operation(
            summary = "Cancel a job",
            description = "Transitions a job to CANCELLED state if permitted by the state machine (CREATED, QUEUED, or RUNNING). " +
                    "Jobs in COMPLETED, FAILED, DEAD_LETTER, RETRYING, or CANCELLED yield 409 Conflict."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job cancelled successfully"),
            @ApiResponse(responseCode = "404", description = "Job not found",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Job cannot be cancelled from its current state or concurrent modification conflict",
                    content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<JobResponse> cancelJob(@PathVariable UUID id,
                                                 @AuthenticationPrincipal ApiPrincipal principal) {
        log.info("Received cancel request for job: id={}", id);
        if (principal != null && !principal.admin()) {
            TenantAccess.requireVisible(principal, jobService.getJob(id).tenantId(), "Job not found: " + id);
        }
        JobResponse response = jobService.cancelJob(id);
        return ResponseEntity.ok(response);
    }
}
