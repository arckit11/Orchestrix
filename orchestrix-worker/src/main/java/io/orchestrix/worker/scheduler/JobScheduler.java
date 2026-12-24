package io.orchestrix.worker.scheduler;

import io.orchestrix.core.dispatch.JobDispatcher;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.execution.AttemptLog;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.core.schedule.JobSchedule;
import io.orchestrix.core.schedule.JobScheduleRepository;
import io.orchestrix.core.workflow.Workflow;
import io.orchestrix.core.workflow.WorkflowRepository;
import io.orchestrix.core.workflow.WorkflowStatus;
import io.orchestrix.worker.config.WorkerProperties;
import io.orchestrix.worker.execution.JobExecutionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Periodic work that moves jobs along without a client request. Every worker runs it;
 * {@code FOR UPDATE SKIP LOCKED} ensures each row is handled by only one of them.
 */
@Component
public class JobScheduler {

    private static final Logger log = LoggerFactory.getLogger(JobScheduler.class);

    private final JobRepository jobRepository;
    private final WorkflowRepository workflowRepository;
    private final JobScheduleRepository scheduleRepository;
    private final JobDispatcher jobDispatcher;
    private final JobExecutionStore executionStore;
    private final WorkerProperties properties;
    private final TransactionTemplate transaction;
    private final AttemptLog attempts;

    public JobScheduler(JobRepository jobRepository, WorkflowRepository workflowRepository,
                        JobScheduleRepository scheduleRepository, JobDispatcher jobDispatcher,
                        JobExecutionStore executionStore, WorkerProperties properties,
                        PlatformTransactionManager transactionManager, AttemptLog attempts) {
        this.attempts = attempts;
        this.jobRepository = jobRepository;
        this.workflowRepository = workflowRepository;
        this.scheduleRepository = scheduleRepository;
        this.jobDispatcher = jobDispatcher;
        this.executionStore = executionStore;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${orchestrix.scheduler.fixed-delay:1000}")
    public void tick() {
        run("workflow progression", this::finishWorkflows);
        run("dispatch of due jobs", this::dispatchDueJobs);
        run("retries", this::requeueRetries);
        run("stale job recovery", this::recoverStaleJobs);
        run("cron schedules", this::fireSchedules);
    }

    /** Each step has its own transaction, and one failing does not stop the others. */
    private void run(String name, Runnable step) {
        try {
            transaction.executeWithoutResult(status -> step.run());
        } catch (RuntimeException e) {
            log.warn("Scheduler step failed, will retry: {}", name, e);
        }
    }

    private void finishWorkflows() {
        for (Workflow workflow : workflowRepository.findReadyToFinish(properties.schedulerBatch())) {
            List<Job> steps = jobRepository.findByWorkflowId(workflow.getId());
            boolean succeeded = steps.stream().allMatch(job -> job.getStatus() == JobStatus.COMPLETED);
            if (!succeeded) {
                // Steps not yet started can never run; independent ones already dispatched finish normally
                steps.stream()
                        .filter(job -> job.getStatus() == JobStatus.CREATED && job.getDispatchedAt() == null)
                        .forEach(Job::cancel);
            }
            workflow.finish(succeeded ? WorkflowStatus.COMPLETED : WorkflowStatus.FAILED);
            log.info("Workflow finished: id={}, status={}", workflow.getId(), workflow.getStatus());
        }
    }

    /** Delayed jobs that are now due, and workflow steps whose dependencies have completed. */
    private void dispatchDueJobs() {
        Instant now = Instant.now();
        for (Job job : jobRepository.findDueForDispatch(now, properties.schedulerBatch())) {
            job.transitionTo(JobStatus.QUEUED);
            job.markDispatched(now);
            jobDispatcher.enqueue(job, JobSubmittedEvent.EVENT_TYPE);
        }
    }

    private void requeueRetries() {
        Instant now = Instant.now();
        for (Job job : jobRepository.findDueForRetry(now, properties.schedulerBatch())) {
            job.transitionTo(JobStatus.QUEUED);
            job.markDispatched(now);
            jobDispatcher.enqueue(job, JobSubmittedEvent.RETRY_EVENT_TYPE);
        }
    }

    private void recoverStaleJobs() {
        Instant cutoff = Instant.now().minus(properties.staleTimeout());
        for (Job job : jobRepository.findStale(cutoff, properties.schedulerBatch())) {
            String error = "Worker " + job.getWorkerId() + " stopped sending heartbeats";
            attempts.finished(job.getId(), job.getAttempts(), AttemptLog.Outcome.LOST, error);
            executionStore.applyFailure(job, error, true);
        }
    }

    private void fireSchedules() {
        Instant now = Instant.now();
        for (JobSchedule schedule : scheduleRepository.findDue(now, properties.schedulerBatch())) {
            Job job = Job.builder()
                    .id(UUID.randomUUID())
                    .tenantId(schedule.getTenantId())
                    .type(schedule.getJobType())
                    .payload(schedule.getPayload())
                    .priority(schedule.getPriority())
                    .maxAttempts(schedule.getMaxAttempts())
                    .build();
            job.markDispatched(now);
            jobDispatcher.enqueue(jobRepository.save(job), JobSubmittedEvent.EVENT_TYPE);
            schedule.fired(now);
            log.info("Schedule fired: id={}, jobId={}, next={}", schedule.getId(), job.getId(), schedule.getNextFireAt());
        }
    }
}
