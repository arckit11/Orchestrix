package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateScheduleRequest(
        @NotBlank @Size(max = 255) String tenantId,
        @NotBlank @Size(max = 255) String name,
        @NotBlank @Size(max = 255) String type,
        @NotNull Object payload,
        JobPriority priority,
        @NotBlank @Size(max = 120)
        @Schema(description = "Six-field cron: second minute hour day month weekday", example = "0 0 2 * * *")
        String cron,
        @Size(max = 64) @Schema(description = "IANA time zone, default UTC", example = "Asia/Kolkata") String timeZone,
        @Min(1) @Max(20) Integer maxAttempts
) {
}
