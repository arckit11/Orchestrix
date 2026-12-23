package io.orchestrix.core.workflow;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface WorkflowRepository extends JpaRepository<Workflow, UUID> {

    Page<Workflow> findByTenantId(String tenantId, Pageable pageable);

    /** RUNNING workflows whose steps have all completed, or where any step has ended unsuccessfully. */
    @Query(value = """
            SELECT * FROM workflows w
            WHERE w.status = 'RUNNING'
              AND (NOT EXISTS (SELECT 1 FROM jobs j WHERE j.workflow_id = w.id AND j.status <> 'COMPLETED')
                   OR EXISTS (SELECT 1 FROM jobs j WHERE j.workflow_id = w.id
                              AND j.status IN ('FAILED', 'DEAD_LETTER', 'CANCELLED')))
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<Workflow> findReadyToFinish(@Param("batchSize") int batchSize);
}
