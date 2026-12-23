package io.orchestrix.api.mapper;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.core.domain.Job;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Maps between {@link Job} domain entities and API DTOs.
 *
 * <p>Payload serialization/deserialization is handled explicitly here so that
 * the controller layer never touches the raw JSON string stored in the entity.</p>
 */
@Component
public class JobMapper {

    private final ObjectMapper objectMapper;

    public JobMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Starts a new {@link Job} from a {@link CreateJobRequest}.
     */
    public Job.Builder toBuilder(CreateJobRequest request, UUID id) {
        return Job.builder()
                .id(id)
                .tenantId(request.tenantId())
                .type(request.type())
                .payload(serializePayload(request.payload()))
                .priority(request.effectivePriority())
                .scheduledAt(request.scheduledAt())
                .maxAttempts(request.maxAttempts());
    }

    /**
     * Converts a {@link Job} entity into a full {@link JobResponse}.
     */
    public JobResponse toResponse(Job job) {
        return new JobResponse(
                job.getId(),
                job.getTenantId(),
                job.getType(),
                deserializePayload(job.getPayload()),
                job.getStatus(),
                job.getPriority(),
                job.getScheduledAt(),
                job.getCreatedAt(),
                job.getUpdatedAt(),
                job.getVersion(),
                job.getAttempts(),
                job.getMaxAttempts(),
                job.getNextRetryAt(),
                job.getLastError(),
                job.getResult() == null ? null : deserializePayload(job.getResult()),
                job.getWorkflowId(),
                job.getStepName()
        );
    }

    /**
     * Converts a {@link Job} entity into a lightweight {@link JobSummaryResponse}.
     */
    public JobSummaryResponse toSummary(Job job) {
        return new JobSummaryResponse(
                job.getId(),
                job.getTenantId(),
                job.getType(),
                job.getStatus(),
                job.getPriority(),
                job.getScheduledAt(),
                job.getCreatedAt(),
                job.getUpdatedAt()
        );
    }

    /** Kafka rejects records near 1 MB, and the payload travels inside the job event. */
    private static final int MAX_PAYLOAD_BYTES = 256 * 1024;

    /** Serializes a client-supplied payload, enforcing the size limit. */
    public String serializePayload(Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            if (json.getBytes(StandardCharsets.UTF_8).length > MAX_PAYLOAD_BYTES) {
                throw new OrchestrixException(ErrorCode.INVALID_REQUEST, "Job payload exceeds 256 KB");
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new OrchestrixException(ErrorCode.INVALID_REQUEST, "Failed to serialize job payload: " + e.getMessage(), e);
        }
    }

    private Object deserializePayload(String json) {
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (JsonProcessingException e) {
            throw new OrchestrixException(ErrorCode.INTERNAL_ERROR, "Failed to deserialize job payload: " + e.getMessage(), e);
        }
    }
}
