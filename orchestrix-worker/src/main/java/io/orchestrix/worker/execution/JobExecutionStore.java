package io.orchestrix.worker.execution;

import io.micrometer.core.instrument.MeterRegistry;
import io.orchestrix.core.dispatch.JobDispatcher;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.execution.AttemptLog;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.worker.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The database side of job execution.
 *
 * <p>Results are fenced by worker id and attempt number: if the job was cancelled, or recovered
 * from this worker and retried elsewhere, a late result is discarded.</p>
 */
@Component
public class JobExecutionStore {

    private static final Logger log = LoggerFactory.getLogger(JobExecutionStore.class);

    /** One claimed attempt. */
    public record Claim(UUID jobId, String tenantId, String type, String payload, int attempt, String correlationId,
                        Map<String, String> inputs) {
    }

    private final JobRepository jobRepository;
    private final JobDispatcher jobDispatcher;
    private final WorkerProperties properties;
    private final MeterRegistry meters;
    private final AttemptLog attempts;

    public JobExecutionStore(JobRepository jobRepository, JobDispatcher jobDispatcher,
                             WorkerProperties properties, MeterRegistry meters, AttemptLog attempts) {
        this.attempts = attempts;
        this.jobRepository = jobRepository;
        this.jobDispatcher = jobDispatcher;
        this.properties = properties;
        this.meters = meters;
    }

    /** Starts an attempt, or returns empty if the job is not waiting to run (for example a duplicate message). */
    @Transactional
    public Optional<Claim> claim(UUID jobId) {
        Job job = jobRepository.findById(jobId).orElse(null);
        if (job == null || !isWaiting(job.getStatus())) {
            return Optional.empty();
        }
        // The message can arrive before the publisher has recorded QUEUED
        if (job.getStatus() == JobStatus.CREATED) {
            job.transitionTo(JobStatus.QUEUED);
        }
        job.startAttempt(properties.id(), Instant.now());
        jobRepository.saveAndFlush(job);
        attempts.started(job.getId(), job.getAttempts(), properties.id());
        return Optional.of(new Claim(job.getId(), job.getTenantId(), job.getType(), job.getPayload(),
                job.getAttempts(), job.getCorrelationId(), inputsOf(job)));
    }

    @Transactional(readOnly = true)
    public boolean isWaitingToRun(UUID jobId) {
        return jobRepository.findById(jobId).map(job -> isWaiting(job.getStatus())).orElse(false);
    }

    /** @return false if this attempt is no longer the job's current one */
    @Transactional
    public boolean heartbeat(Claim claim) {
        return jobRepository.heartbeat(claim.jobId(), properties.id(), claim.attempt(), Instant.now()) == 1;
    }

    @Transactional
    public boolean complete(Claim claim, String resultJson) {
        Optional<Job> job = current(claim);
        job.ifPresent(j -> {
            j.complete(resultJson);
            jobRepository.saveAndFlush(j);
            attempts.finished(j.getId(), j.getAttempts(), AttemptLog.Outcome.COMPLETED, null);
        });
        return job.isPresent();
    }

    @Transactional
    public void fail(Claim claim, String error, boolean retryable) {
        current(claim).ifPresent(job -> {
            applyFailure(job, error, retryable);
            jobRepository.saveAndFlush(job);
        });
    }

    /** Decides between retry, permanent failure and dead-lettering. Requires an open transaction. */
    public void applyFailure(Job job, String error, boolean retryable) {
        meters.counter("orchestrix.jobs.failed", "retryable", Boolean.toString(retryable)).increment();
        // Does nothing if the attempt was already recorded as lost
        attempts.finished(job.getId(), job.getAttempts(), AttemptLog.Outcome.FAILED, error);
        if (!retryable) {
            job.fail(error);
        } else if (job.getAttempts() < job.getMaxAttempts()) {
            job.scheduleRetry(error, Instant.now().plus(backoff(job.getAttempts())));
        } else {
            job.deadLetter(error);
            jobDispatcher.enqueue(job, JobSubmittedEvent.DEAD_LETTER_EVENT_TYPE);
            meters.counter("orchestrix.jobs.dead_lettered").increment();
        }
        log.warn("Job attempt failed: id={}, attempt={}/{}, newStatus={}, error={}",
                job.getId(), job.getAttempts(), job.getMaxAttempts(), job.getStatus(), error);
    }

    /** Exponential backoff with jitter. */
    private Duration backoff(int attempt) {
        long base = properties.retryBaseDelay().toMillis();
        long exponential = base << Math.min(Math.max(attempt - 1, 0), 20);
        long capped = Math.min(exponential, properties.retryMaxDelay().toMillis());
        return Duration.ofMillis(capped + ThreadLocalRandom.current().nextLong(base + 1));
    }

    private Optional<Job> current(Claim claim) {
        return jobRepository.findById(claim.jobId())
                .filter(job -> job.getStatus() == JobStatus.RUNNING
                        && job.getAttempts() == claim.attempt()
                        && properties.id().equals(job.getWorkerId()));
    }

    private Map<String, String> inputsOf(Job job) {
        if (job.getWorkflowId() == null) {
            return Map.of();
        }
        Map<String, String> inputs = new HashMap<>();
        for (Object[] row : jobRepository.findDependencyResults(job.getId())) {
            if (row[1] != null) {
                inputs.put((String) row[0], (String) row[1]);
            }
        }
        return inputs;
    }

    private static boolean isWaiting(JobStatus status) {
        return status == JobStatus.CREATED || status == JobStatus.QUEUED;
    }
}
