package io.orchestrix.core.repository;

import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Job} persistence operations.
 *
 * <p>Extends {@link JpaSpecificationExecutor} to support dynamic filtering
 * (by status, priority, type, tenant) without proliferating query methods.</p>
 */
@Repository
public interface JobRepository extends JpaRepository<Job, UUID>, JpaSpecificationExecutor<Job> {

    Page<Job> findByStatus(JobStatus status, Pageable pageable);

    Page<Job> findByTenantId(String tenantId, Pageable pageable);

    Page<Job> findByTenantIdAndStatus(String tenantId, JobStatus status, Pageable pageable);
}
