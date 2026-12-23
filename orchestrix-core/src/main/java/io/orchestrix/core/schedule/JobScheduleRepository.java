package io.orchestrix.core.schedule;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface JobScheduleRepository extends JpaRepository<JobSchedule, UUID> {

    List<JobSchedule> findByTenantIdOrderByName(String tenantId);

    boolean existsByTenantIdAndName(String tenantId, String name);

    @Query(value = """
            SELECT * FROM job_schedules
            WHERE enabled AND next_fire_at <= :now
            ORDER BY next_fire_at
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<JobSchedule> findDue(@Param("now") Instant now, @Param("batchSize") int batchSize);
}
