package io.orchestrix.core.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Spring Data JPA repository for transactional outbox events.
 *
 * <p>Provides concurrency-safe batch polling using PostgreSQL {@code FOR UPDATE SKIP LOCKED}
 * semantics to allow horizontally scaled publishers without lock contention or duplicated claiming.</p>
 */
@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Acquires up to {@code batchSize} pending outbox events ordered by creation timestamp,
     * locking them with {@code FOR UPDATE SKIP LOCKED}.
     *
     * <p>Any concurrent publisher instance executing this query concurrently will skip
     * rows currently locked by other transactions, preventing lock wait stalls and duplicate work.</p>
     *
     * @param batchSize maximum number of events to select
     * @return locked pending outbox events
     */
    @Query(value = """
            SELECT * FROM outbox_events
            WHERE status = 'PENDING'
            ORDER BY created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> findPendingEventsForUpdate(@Param("batchSize") int batchSize);

    /**
     * Finds all outbox events for a given aggregate (e.g., job ID).
     *
     * @param aggregateId the aggregate root identifier
     * @return list of matching events
     */
    List<OutboxEvent> findByAggregateId(UUID aggregateId);

    /** Retention cleanup of successfully published events. */
    @Modifying
    @Query("delete from OutboxEvent e where e.status = io.orchestrix.core.outbox.OutboxStatus.PUBLISHED and e.publishedAt < :cutoff")
    int deletePublishedBefore(@Param("cutoff") Instant cutoff);

    /**
     * Counts outbox events matching the specified lifecycle status.
     *
     * @param status the target status
     * @return count of matching events
     */
    long countByStatus(OutboxStatus status);
}
