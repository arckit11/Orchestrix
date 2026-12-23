package io.orchestrix.api.dto;

import io.orchestrix.core.workflow.WorkflowStatus;

import java.time.Instant;
import java.util.UUID;

/** A workflow as shown in lists. */
public record WorkflowSummaryResponse(
        UUID id,
        String tenantId,
        String name,
        WorkflowStatus status,
        Instant createdAt,
        long totalSteps,
        long completedSteps
) {
}
