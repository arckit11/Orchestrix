package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload for transitioning a job to a new target status.
 */
@Schema(description = "Request to transition a job to a new target status")
public record TransitionJobRequest(

        @NotNull(message = "targetStatus must not be null")
        @Schema(description = "Target lifecycle status", example = "RUNNING")
        JobStatus targetStatus
) {
}
