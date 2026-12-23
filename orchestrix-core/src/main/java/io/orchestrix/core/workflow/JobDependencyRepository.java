package io.orchestrix.core.workflow;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface JobDependencyRepository extends JpaRepository<JobDependency, JobDependency.Key> {

    List<JobDependency> findByJobIdIn(Collection<UUID> jobIds);
}
