package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** A workflow: named steps and the dependencies between them. */
public record CreateWorkflowRequest(
        @NotBlank @Size(max = 255) String tenantId,
        @NotBlank @Size(max = 255) String name,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid Step> steps
) {
    public record Step(
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(max = 255) String type,
            @NotNull Object payload,
            JobPriority priority,
            @Min(1) @Max(20) Integer maxAttempts,
            List<@NotBlank String> dependsOn
    ) {
        public List<String> dependencies() {
            return dependsOn == null ? List.of() : dependsOn.stream().distinct().toList();
        }
    }
}
