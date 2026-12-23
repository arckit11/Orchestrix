package io.orchestrix.api.service;

import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.repository.JobRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Summary figures for the dashboard overview. */
@Service
public class StatsService {

    private static final int HOURS = 24;

    public record Hour(Instant start, long created) {
    }

    /** @param createdPerHour the last 24 clock hours, oldest first, including empty ones */
    public record Stats(long total, Map<JobStatus, Long> byStatus, List<Hour> createdPerHour) {
    }

    private final JobRepository jobRepository;

    public StatsService(JobRepository jobRepository) {
        this.jobRepository = jobRepository;
    }

    /** @param tenantId tenant to count, or null for all */
    @Transactional(readOnly = true)
    public Stats stats(String tenantId) {
        Map<JobStatus, Long> byStatus = new EnumMap<>(JobStatus.class);
        for (JobStatus status : JobStatus.values()) {
            byStatus.put(status, 0L);
        }
        var statusRows = tenantId == null ? jobRepository.countByStatus() : jobRepository.countByStatus(tenantId);
        statusRows.forEach(row -> byStatus.put((JobStatus) row[0], (Long) row[1]));

        Instant first = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(HOURS - 1, ChronoUnit.HOURS);
        var hourRows = tenantId == null
                ? jobRepository.countCreatedPerHour(first)
                : jobRepository.countCreatedPerHour(first, tenantId);
        Map<Long, Long> perHour = hourRows.stream().collect(Collectors.toMap(
                row -> ((Number) row[0]).longValue(), row -> ((Number) row[1]).longValue()));

        List<Hour> hours = new ArrayList<>(HOURS);
        for (int i = 0; i < HOURS; i++) {
            Instant start = first.plus(i, ChronoUnit.HOURS);
            hours.add(new Hour(start, perHour.getOrDefault(start.getEpochSecond(), 0L)));
        }
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        return new Stats(total, byStatus, hours);
    }
}
