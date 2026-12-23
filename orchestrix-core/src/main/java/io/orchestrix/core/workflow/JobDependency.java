package io.orchestrix.core.workflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.UUID;

/** Edge of a workflow graph: {@code jobId} may only start after {@code dependsOnJobId} completed. */
@Entity
@Table(name = "job_dependencies")
@IdClass(JobDependency.Key.class)
public class JobDependency {

    public record Key(UUID jobId, UUID dependsOnJobId) implements Serializable {
    }

    @Id
    @Column(name = "job_id")
    private UUID jobId;

    @Id
    @Column(name = "depends_on_job_id")
    private UUID dependsOnJobId;

    protected JobDependency() {
    }

    public JobDependency(UUID jobId, UUID dependsOnJobId) {
        this.jobId = jobId;
        this.dependsOnJobId = dependsOnJobId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public UUID getDependsOnJobId() {
        return dependsOnJobId;
    }
}
