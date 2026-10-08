package io.orchestrix.core.repository;

import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import org.springframework.data.jpa.domain.Specification;

/**
 * Dynamic JPA Specifications for building composable {@link Job} queries.
 *
 * <p>Specifications are combined with {@code Specification.where(...).and(...)}
 * to compose complex filter predicates without writing JPQL for each combination.</p>
 */
public final class JobSpecifications {

    private JobSpecifications() {
        // Utility class
    }

    public static Specification<Job> hasStatus(JobStatus status) {
        return (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    public static Specification<Job> hasPriority(JobPriority priority) {
        return (root, query, cb) -> cb.equal(root.get("priority"), priority);
    }

    public static Specification<Job> hasType(String type) {
        return (root, query, cb) -> cb.equal(root.get("type"), type);
    }

    public static Specification<Job> hasTenantId(String tenantId) {
        return (root, query, cb) -> cb.equal(root.get("tenantId"), tenantId);
    }
}
