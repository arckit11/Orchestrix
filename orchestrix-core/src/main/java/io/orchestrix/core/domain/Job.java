package io.orchestrix.core.domain;

import io.orchestrix.common.error.ConflictException;
import io.orchestrix.common.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Core aggregate root representing an asynchronous unit of work in Orchestrix.
 *
 * <p>Invariants enforced by this entity:</p>
 * <ul>
 *   <li>State transitions follow the {@link JobStatus} finite state machine</li>
 *   <li>Optimistic locking via {@code version} prevents lost updates</li>
 *   <li>Audit timestamps ({@code createdAt}, {@code updatedAt}) are managed by JPA lifecycle callbacks</li>
 * </ul>
 */
@Entity
@Table(name = "jobs")
public class Job {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "type", nullable = false)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 50)
    private JobStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 50)
    private JobPriority priority;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "idempotency_key", updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", length = 64, updatable = false)
    private String requestHash;

    @Column(name = "correlation_id")
    private String correlationId;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    @Column(name = "worker_id")
    private String workerId;

    @Column(name = "heartbeat_at")
    private Instant heartbeatAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result", columnDefinition = "jsonb")
    private String result;

    @Column(name = "workflow_id", updatable = false)
    private UUID workflowId;

    @Column(name = "step_name", updatable = false)
    private String stepName;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    // JPA requires a no-arg constructor
    protected Job() {
    }

    private Job(Builder builder) {
        this.id = builder.id;
        this.tenantId = builder.tenantId;
        this.type = builder.type;
        this.payload = builder.payload;
        this.status = builder.status;
        this.priority = builder.priority;
        this.scheduledAt = builder.scheduledAt;
        this.idempotencyKey = builder.idempotencyKey;
        this.requestHash = builder.requestHash;
        this.correlationId = builder.correlationId;
        this.maxAttempts = builder.maxAttempts;
        this.workflowId = builder.workflowId;
        this.stepName = builder.stepName;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    // --- Domain operations ---

    /**
     * Transitions the job to the specified target status, enforcing the state machine.
     *
     * @param target the desired target status
     * @throws InvalidStateTransitionException if the transition is invalid
     */
    public void transitionTo(JobStatus target) {
        JobStateMachine.transition(this, target);
    }

    /**
     * Cancels the job if it is in a cancellable state.
     *
     * @throws InvalidStateTransitionException if the job cannot be cancelled from its current state
     */
    public void cancel() {
        JobStateMachine.transition(this, JobStatus.CANCELLED);
    }

    /** Records that a dispatch event for this job has been written to the outbox. */
    public void markDispatched(Instant at) {
        this.dispatchedAt = at;
    }

    /** Claims a QUEUED job for one execution attempt. */
    public void startAttempt(String workerId, Instant now) {
        transitionTo(JobStatus.RUNNING);
        this.attempts++;
        this.workerId = workerId;
        this.heartbeatAt = now;
        this.nextRetryAt = null;
    }

    public void complete(String resultJson) {
        transitionTo(JobStatus.COMPLETED);
        this.result = resultJson;
        this.lastError = null;
    }

    /** Permanent failure that is not retried automatically. */
    public void fail(String error) {
        transitionTo(JobStatus.FAILED);
        this.lastError = truncate(error);
    }

    public void scheduleRetry(String error, Instant retryAt) {
        transitionTo(JobStatus.RETRYING);
        this.lastError = truncate(error);
        this.nextRetryAt = retryAt;
    }

    /** Retry budget exhausted. */
    public void deadLetter(String error) {
        if (status == JobStatus.RUNNING) {
            transitionTo(JobStatus.RETRYING);
        }
        transitionTo(JobStatus.DEAD_LETTER);
        this.lastError = truncate(error);
    }

    private static String truncate(String error) {
        return error == null || error.length() <= 2000 ? error : error.substring(0, 2000);
    }

    /**
     * Internal mutation invoked strictly by {@link JobStateMachine#transition(Job, JobStatus)}.
     */
    void setStatus(JobStatus status) {
        this.status = status;
    }

    // --- Getters (no setters: state changes go through domain methods) ---

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getType() {
        return type;
    }

    public String getPayload() {
        return payload;
    }

    public JobStatus getStatus() {
        return status;
    }

    public JobPriority getPriority() {
        return priority;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public int getAttempts() {
        return attempts;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public Instant getNextRetryAt() {
        return nextRetryAt;
    }

    public Instant getDispatchedAt() {
        return dispatchedAt;
    }

    public String getWorkerId() {
        return workerId;
    }

    public Instant getHeartbeatAt() {
        return heartbeatAt;
    }

    public String getLastError() {
        return lastError;
    }

    public String getResult() {
        return result;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }

    public String getStepName() {
        return stepName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Job job = (Job) o;
        return Objects.equals(id, job.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "Job{id=" + id + ", tenantId='" + tenantId + "', type='" + type
                + "', status=" + status + ", priority=" + priority + '}';
    }

    // --- Builder ---

    public static Builder builder() {
        return new Builder();
    }

    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    public static final class Builder {
        private UUID id;
        private String tenantId;
        private String type;
        private String payload;
        private JobStatus status = JobStatus.CREATED;
        private JobPriority priority = JobPriority.NORMAL;
        private Instant scheduledAt;
        private String idempotencyKey;
        private String requestHash;
        private String correlationId;
        private int maxAttempts = DEFAULT_MAX_ATTEMPTS;
        private UUID workflowId;
        private String stepName;

        private Builder() {
        }

        public Builder id(UUID id) {
            this.id = id;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder type(String type) {
            this.type = type;
            return this;
        }

        public Builder payload(String payload) {
            this.payload = payload;
            return this;
        }

        public Builder status(JobStatus status) {
            this.status = status;
            return this;
        }

        public Builder priority(JobPriority priority) {
            this.priority = priority;
            return this;
        }

        public Builder scheduledAt(Instant scheduledAt) {
            this.scheduledAt = scheduledAt;
            return this;
        }

        public Builder idempotency(String idempotencyKey, String requestHash) {
            this.idempotencyKey = idempotencyKey;
            this.requestHash = requestHash;
            return this;
        }

        public Builder correlationId(String correlationId) {
            this.correlationId = correlationId;
            return this;
        }

        public Builder maxAttempts(Integer maxAttempts) {
            this.maxAttempts = maxAttempts != null ? maxAttempts : DEFAULT_MAX_ATTEMPTS;
            return this;
        }

        public Builder workflowStep(UUID workflowId, String stepName) {
            this.workflowId = workflowId;
            this.stepName = stepName;
            return this;
        }

        public Job build() {
            Objects.requireNonNull(id, "Job id must not be null");
            Objects.requireNonNull(tenantId, "Job tenantId must not be null");
            Objects.requireNonNull(type, "Job type must not be null");
            Objects.requireNonNull(payload, "Job payload must not be null");
            Objects.requireNonNull(status, "Job status must not be null");
            Objects.requireNonNull(priority, "Job priority must not be null");
            return new Job(this);
        }
    }
}
