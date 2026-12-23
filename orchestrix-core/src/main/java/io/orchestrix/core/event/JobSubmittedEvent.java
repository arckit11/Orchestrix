package io.orchestrix.core.event;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Event contract published to Kafka when a new job is submitted to Orchestrix.
 *
 * <p>Decoupled from internal JPA entities and versioned explicitly to allow safe
 * schema evolution without breaking downstream consumers (future workers).</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record JobSubmittedEvent(
        @JsonProperty("eventId") UUID eventId,
        @JsonProperty("eventType") String eventType,
        @JsonProperty("schemaVersion") int schemaVersion,
        @JsonProperty("jobId") UUID jobId,
        @JsonProperty("tenantId") String tenantId,
        @JsonProperty("jobType") String jobType,
        @JsonProperty("priority") JobPriority priority,
        @JsonProperty("occurredAt") Instant occurredAt,
        @JsonProperty("correlationId") String correlationId,
        @JsonProperty("payload") String payload
) {

    public static final String EVENT_TYPE = "JOB_SUBMITTED";
    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String RETRY_EVENT_TYPE = "JOB_RETRY";
    public static final String DEAD_LETTER_EVENT_TYPE = "JOB_DEAD_LETTERED";

    public JobSubmittedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(jobId, "jobId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(jobType, "jobType must not be null");
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }

    public static Builder builder() {
        return new Builder();
    }

    public static JobSubmittedEvent fromJob(Job job, String correlationId) {
        return fromJob(job, correlationId, EVENT_TYPE);
    }

    public static JobSubmittedEvent fromJob(Job job, String correlationId, String eventType) {
        return builder()
                .eventId(UUID.randomUUID())
                .eventType(eventType)
                .schemaVersion(CURRENT_SCHEMA_VERSION)
                .jobId(job.getId())
                .tenantId(job.getTenantId())
                .jobType(job.getType())
                .priority(job.getPriority())
                .occurredAt(job.getCreatedAt() != null ? job.getCreatedAt() : Instant.now())
                .correlationId(correlationId)
                .payload(job.getPayload())
                .build();
    }

    public static final class Builder {
        private UUID eventId = UUID.randomUUID();
        private String eventType = EVENT_TYPE;
        private int schemaVersion = CURRENT_SCHEMA_VERSION;
        private UUID jobId;
        private String tenantId;
        private String jobType;
        private JobPriority priority;
        private Instant occurredAt = Instant.now();
        private String correlationId;
        private String payload;

        public Builder eventId(UUID eventId) {
            this.eventId = eventId;
            return this;
        }

        public Builder eventType(String eventType) {
            this.eventType = eventType;
            return this;
        }

        public Builder schemaVersion(int schemaVersion) {
            this.schemaVersion = schemaVersion;
            return this;
        }

        public Builder jobId(UUID jobId) {
            this.jobId = jobId;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder jobType(String jobType) {
            this.jobType = jobType;
            return this;
        }

        public Builder priority(JobPriority priority) {
            this.priority = priority;
            return this;
        }

        public Builder occurredAt(Instant occurredAt) {
            this.occurredAt = occurredAt;
            return this;
        }

        public Builder correlationId(String correlationId) {
            this.correlationId = correlationId;
            return this;
        }

        public Builder payload(String payload) {
            this.payload = payload;
            return this;
        }

        public JobSubmittedEvent build() {
            return new JobSubmittedEvent(
                    eventId,
                    eventType,
                    schemaVersion,
                    jobId,
                    tenantId,
                    jobType,
                    priority,
                    occurredAt,
                    correlationId,
                    payload
            );
        }
    }
}
