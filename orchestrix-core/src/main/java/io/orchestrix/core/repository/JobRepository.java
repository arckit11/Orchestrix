package io.orchestrix.core.repository;

import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Job} persistence operations.
 *
 * <p>Extends {@link JpaSpecificationExecutor} to support dynamic filtering
 * (by status, priority, type, tenant) without proliferating query methods.</p>
 */
@Repository
public interface JobRepository extends JpaRepository<Job, UUID>, JpaSpecificationExecutor<Job> {

    Optional<Job> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    List<Job> findByWorkflowId(UUID workflowId);

    /** Due, not-yet-dispatched jobs whose workflow dependencies (if any) have all completed. */
    @Query(value = """
            SELECT * FROM jobs j
            WHERE j.status = 'CREATED' AND j.dispatched_at IS NULL
              AND (j.scheduled_at IS NULL OR j.scheduled_at <= :now)
              AND NOT EXISTS (SELECT 1 FROM job_dependencies d JOIN jobs p ON p.id = d.depends_on_job_id
                              WHERE d.job_id = j.id AND p.status <> 'COMPLETED')
            ORDER BY j.created_at
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Job> findDueForDispatch(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Query(value = """
            SELECT * FROM jobs
            WHERE status = 'RETRYING' AND (next_retry_at IS NULL OR next_retry_at <= :now)
            ORDER BY next_retry_at
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Job> findDueForRetry(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /** RUNNING jobs claimed by a worker that has stopped sending heartbeats. */
    @Query(value = """
            SELECT * FROM jobs
            WHERE status = 'RUNNING' AND worker_id IS NOT NULL AND heartbeat_at < :cutoff
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Job> findStale(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    /** Heartbeat that deliberately leaves the optimistic-lock version untouched. */
    @Modifying
    @Query("""
            update Job j set j.heartbeatAt = :now
            where j.id = :id and j.status = io.orchestrix.core.domain.JobStatus.RUNNING
              and j.workerId = :workerId and j.attempts = :attempt
            """)
    int heartbeat(@Param("id") UUID id, @Param("workerId") String workerId,
                  @Param("attempt") int attempt, @Param("now") Instant now);

    /** CREATED to QUEUED once the dispatch event is on Kafka; a no-op if a worker got there first. */
    @Modifying
    @Query("""
            update Job j set j.status = io.orchestrix.core.domain.JobStatus.QUEUED,
                             j.version = j.version + 1, j.updatedAt = :now
            where j.id = :id and j.status = io.orchestrix.core.domain.JobStatus.CREATED
            """)
    int markQueued(@Param("id") UUID id, @Param("now") Instant now);

    Page<Job> findByStatus(JobStatus status, Pageable pageable);

    Page<Job> findByTenantId(String tenantId, Pageable pageable);

    Page<Job> findByTenantIdAndStatus(String tenantId, JobStatus status, Pageable pageable);
}
