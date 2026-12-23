package io.orchestrix.core.schedule;

import io.orchestrix.core.domain.JobPriority;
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
import org.springframework.scheduling.support.CronExpression;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * A recurring job definition. Uses Spring's six-field cron syntax
 * (second minute hour day-of-month month day-of-week).
 */
@Entity
@Table(name = "job_schedules")
public class JobSchedule {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private String tenantId;

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    @Column(name = "job_type", nullable = false, updatable = false)
    private String jobType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 50, updatable = false)
    private JobPriority priority;

    @Column(name = "cron_expression", nullable = false, length = 120, updatable = false)
    private String cronExpression;

    @Column(name = "time_zone", nullable = false, length = 64, updatable = false)
    private String timeZone;

    @Column(name = "max_attempts", nullable = false, updatable = false)
    private int maxAttempts;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "next_fire_at")
    private Instant nextFireAt;

    @Column(name = "last_fired_at")
    private Instant lastFiredAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected JobSchedule() {
    }

    /**
     * @throws IllegalArgumentException if the cron expression is invalid or never fires
     * @throws java.time.DateTimeException if the time zone is unknown
     */
    public JobSchedule(UUID id, String tenantId, String name, String jobType, String payload,
                       JobPriority priority, String cronExpression, String timeZone, int maxAttempts) {
        this.id = id;
        this.tenantId = tenantId;
        this.name = name;
        this.jobType = jobType;
        this.payload = payload;
        this.priority = priority;
        this.cronExpression = cronExpression;
        this.timeZone = timeZone;
        this.maxAttempts = maxAttempts;
        this.enabled = true;
        this.nextFireAt = nextAfter(Instant.now());
        if (nextFireAt == null) {
            throw new IllegalArgumentException("Cron expression never fires: " + cronExpression);
        }
    }

    private Instant nextAfter(Instant after) {
        ZonedDateTime next = CronExpression.parse(cronExpression).next(after.atZone(ZoneId.of(timeZone)));
        return next == null ? null : next.toInstant();
    }

    /** Records a firing. Occurrences missed while no worker was running are skipped, not replayed. */
    public void fired(Instant now) {
        lastFiredAt = now;
        nextFireAt = nextAfter(now);
    }

    public void pause() {
        enabled = false;
    }

    public void resume() {
        enabled = true;
        nextFireAt = nextAfter(Instant.now());
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getName() {
        return name;
    }

    public String getJobType() {
        return jobType;
    }

    public String getPayload() {
        return payload;
    }

    public JobPriority getPriority() {
        return priority;
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getNextFireAt() {
        return nextFireAt;
    }

    public Instant getLastFiredAt() {
        return lastFiredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
