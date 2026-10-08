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
     * @throws ConflictException if the transition is invalid
     */
    public void transitionTo(JobStatus target) {
        if (!this.status.canTransitionTo(target)) {
            throw new ConflictException(
                    ErrorCode.JOB_STATE_CONFLICT,
                    String.format("Cannot transition job %s from %s to %s", this.id, this.status, target)
            );
        }
        this.status = target;
    }

    /**
     * Cancels the job if it is in a cancellable state.
     *
     * @throws ConflictException if the job cannot be cancelled from its current state
     */
    public void cancel() {
        if (!this.status.isCancellable()) {
            throw new ConflictException(
                    ErrorCode.JOB_STATE_CONFLICT,
                    String.format("Cannot cancel job %s in terminal state %s", this.id, this.status)
            );
        }
        this.status = JobStatus.CANCELLED;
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

    public static final class Builder {
        private UUID id;
        private String tenantId;
        private String type;
        private String payload;
        private JobStatus status = JobStatus.CREATED;
        private JobPriority priority = JobPriority.NORMAL;
        private Instant scheduledAt;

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
