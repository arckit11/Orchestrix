package io.orchestrix.api.dto;

import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.workflow.WorkflowStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WorkflowResponse(
        UUID id,
        String tenantId,
        String name,
        WorkflowStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<Step> steps
) {
    public record Step(String name, UUID jobId, JobStatus status, List<String> dependsOn) {
    }
}
