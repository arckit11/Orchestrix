package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;

/**
 * Inbound request payload for creating a new job.
 */
@Schema(description = "Request to create a new job")
public record CreateJobRequest(

        @NotBlank(message = "tenantId must not be blank")
        @Size(max = 255, message = "tenantId must not exceed 255 characters")
        @Schema(description = "Tenant isolation identifier", example = "tenant-acme-123")
        String tenantId,

        @NotBlank(message = "type must not be blank")
        @Size(max = 255, message = "type must not exceed 255 characters")
        @Schema(description = "Job type discriminator", example = "email.send")
        String type,

        @NotNull(message = "payload must not be null")
        @Schema(description = "Arbitrary JSON payload for job execution", example = "{\"to\":\"user@example.com\",\"subject\":\"Welcome\"}")
        Object payload,

        @Schema(description = "Execution priority tier. Defaults to NORMAL if not specified", example = "NORMAL")
        JobPriority priority,

        @Schema(description = "Optional future execution time. Null means execute as soon as possible", example = "2026-12-01T00:00:00Z")
        Instant scheduledAt,

        @Min(value = 1, message = "maxAttempts must be at least 1")
        @Max(value = 20, message = "maxAttempts must not exceed 20")
        @Schema(description = "Attempts allowed before dead-lettering. Defaults to 3", example = "3")
        Integer maxAttempts
) {
    public CreateJobRequest(String tenantId, String type, Object payload, JobPriority priority, Instant scheduledAt) {
        this(tenantId, type, payload, priority, scheduledAt, null);
    }

    /**
     * Returns the effective priority, defaulting to NORMAL if not provided.
     */
    public JobPriority effectivePriority() {
        return priority != null ? priority : JobPriority.NORMAL;
    }
}
