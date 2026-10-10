package io.orchestrix.core.outbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entity representing an outbox event persisted atomically alongside domain aggregate state.
 *
 * <p>Implements the Transactional Outbox Pattern to guarantee at-least-once event delivery
 * to Apache Kafka without dual-write distributed transaction hazards.</p>
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, length = 64, updatable = false)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false)
    private UUID aggregateId;

    @Column(name = "event_type", nullable = false, length = 64, updatable = false)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OutboxStatus status;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEvent() {
    }

    private OutboxEvent(Builder builder) {
        this.id = builder.id;
        this.aggregateType = builder.aggregateType;
        this.aggregateId = builder.aggregateId;
        this.eventType = builder.eventType;
        this.payload = builder.payload;
        this.status = builder.status != null ? builder.status : OutboxStatus.PENDING;
        this.attempts = builder.attempts;
        this.createdAt = builder.createdAt;
        this.publishedAt = builder.publishedAt;
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.status == null) {
            this.status = OutboxStatus.PENDING;
        }
    }

    // --- State mutation domain methods ---

    /**
     * Marks the outbox event as successfully published to Kafka broker.
     *
     * @param publishedAt the instant publication was acknowledged
     */
    public void markPublished(Instant publishedAt) {
        this.status = OutboxStatus.PUBLISHED;
        this.publishedAt = Objects.requireNonNull(publishedAt, "publishedAt must not be null");
    }

    /**
     * Records a publication failure, incrementing attempt counter.
     * If attempts reach or exceed the given threshold, marks status as FAILED.
     *
     * @param maxAttempts maximum retry threshold before marking FAILED
     */
    public void recordFailure(int maxAttempts) {
        this.attempts++;
        if (maxAttempts > 0 && this.attempts >= maxAttempts) {
            this.status = OutboxStatus.FAILED;
        }
    }

    /**
     * Records a publication attempt without immediately marking the event FAILED.
     */
    public void incrementAttempts() {
        this.attempts++;
    }

    // --- Getters ---

    public UUID getId() {
        return id;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public UUID getAggregateId() {
        return aggregateId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayload() {
        return payload;
    }

    public OutboxStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        OutboxEvent that = (OutboxEvent) o;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "OutboxEvent{" +
                "id=" + id +
                ", aggregateType='" + aggregateType + '\'' +
                ", aggregateId=" + aggregateId +
                ", eventType='" + eventType + '\'' +
                ", status=" + status +
                ", attempts=" + attempts +
                ", createdAt=" + createdAt +
                ", publishedAt=" + publishedAt +
                '}';
    }

    // --- Builder ---

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private UUID id;
        private String aggregateType;
        private UUID aggregateId;
        private String eventType;
        private String payload;
        private OutboxStatus status = OutboxStatus.PENDING;
        private int attempts = 0;
        private Instant createdAt;
        private Instant publishedAt;

        private Builder() {
        }

        public Builder id(UUID id) {
            this.id = id;
            return this;
        }

        public Builder aggregateType(String aggregateType) {
            this.aggregateType = aggregateType;
            return this;
        }

        public Builder aggregateId(UUID aggregateId) {
            this.aggregateId = aggregateId;
            return this;
        }

        public Builder eventType(String eventType) {
            this.eventType = eventType;
            return this;
        }

        public Builder payload(String payload) {
            this.payload = payload;
            return this;
        }

        public Builder status(OutboxStatus status) {
            this.status = status;
            return this;
        }

        public Builder attempts(int attempts) {
            this.attempts = attempts;
            return this;
        }

        public Builder createdAt(Instant createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder publishedAt(Instant publishedAt) {
            this.publishedAt = publishedAt;
            return this;
        }

        public OutboxEvent build() {
            Objects.requireNonNull(id, "OutboxEvent id must not be null");
            Objects.requireNonNull(aggregateType, "OutboxEvent aggregateType must not be null");
            Objects.requireNonNull(aggregateId, "OutboxEvent aggregateId must not be null");
            Objects.requireNonNull(eventType, "OutboxEvent eventType must not be null");
            Objects.requireNonNull(payload, "OutboxEvent payload must not be null");
            return new OutboxEvent(this);
        }
    }
}
