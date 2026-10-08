package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight job summary returned in paginated list responses.
 * Excludes the full payload to reduce response size.
 */
@Schema(description = "Job summary for list responses (excludes payload)")
public record JobSummaryResponse(

        @Schema(description = "Unique job identifier")
        UUID id,

        @Schema(description = "Tenant isolation identifier")
        String tenantId,

        @Schema(description = "Job type discriminator")
        String type,

        @Schema(description = "Current lifecycle status")
        JobStatus status,

        @Schema(description = "Execution priority tier")
        JobPriority priority,

        @Schema(description = "Optional scheduled execution time")
        Instant scheduledAt,

        @Schema(description = "Creation timestamp")
        Instant createdAt,

        @Schema(description = "Last update timestamp")
        Instant updatedAt
) {
}
