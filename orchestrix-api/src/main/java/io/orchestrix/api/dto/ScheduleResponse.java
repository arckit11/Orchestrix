package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobPriority;

import java.time.Instant;
import java.util.UUID;

public record ScheduleResponse(
        UUID id,
        String tenantId,
        String name,
        String type,
        JobPriority priority,
        String cron,
        String timeZone,
        int maxAttempts,
        boolean enabled,
        Instant nextFireAt,
        Instant lastFiredAt,
        Instant createdAt
) {
}
