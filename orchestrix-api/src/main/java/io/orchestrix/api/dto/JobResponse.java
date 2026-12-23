package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * Full job representation returned for single-job detail queries.
 */
@Schema(description = "Full job detail response")
public record JobResponse(

        @Schema(description = "Unique job identifier")
        UUID id,

        @Schema(description = "Tenant isolation identifier")
        String tenantId,

        @Schema(description = "Job type discriminator")
        String type,

        @Schema(description = "Job execution payload (JSON)")
        Object payload,

        @Schema(description = "Current lifecycle status")
        JobStatus status,

        @Schema(description = "Execution priority tier")
        JobPriority priority,

        @Schema(description = "Optional scheduled execution time")
        Instant scheduledAt,

        @Schema(description = "Creation timestamp")
        Instant createdAt,

        @Schema(description = "Last update timestamp")
        Instant updatedAt,

        @Schema(description = "Optimistic locking version")
        Long version,

        @Schema(description = "Execution attempts started so far")
        int attempts,

        @Schema(description = "Attempts allowed before the job is dead-lettered")
        int maxAttempts,

        @Schema(description = "When the next retry is due, while RETRYING")
        Instant nextRetryAt,

        @Schema(description = "Error from the most recent failed attempt")
        String lastError,

        @Schema(description = "Handler result (JSON), once COMPLETED")
        Object result,

        @Schema(description = "Owning workflow, if the job is a workflow step")
        UUID workflowId,

        @Schema(description = "Step name within the workflow")
        String stepName
) {
}
