package io.orchestrix.worker.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.orchestrix.common.util.CorrelationIdContext;
import io.orchestrix.worker.config.WorkerProperties;
import io.orchestrix.worker.handler.JobContext;
import io.orchestrix.worker.handler.JobHandler;
import io.orchestrix.worker.handler.NonRetryableJobException;
import jakarta.annotation.PreDestroy;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Runs one job: lock, claim, execute with heartbeat and timeout, record the outcome. */
@Component
public class JobProcessor {

    private static final Logger log = LoggerFactory.getLogger(JobProcessor.class);

    public enum Result {
        /** An attempt ran and its outcome was recorded. */
        DONE,
        /** Nothing to do, for example a duplicate message. */
        SKIPPED,
        /** Another worker holds the lock on a job that is still waiting; try again shortly. */
        BUSY
    }

    private final JobExecutionStore store;
    private final RedissonClient redisson;
    private final ObjectMapper objectMapper;
    private final WorkerProperties properties;
    private final MeterRegistry meters;
    private final Map<String, JobHandler> handlers;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor();
    private final AtomicInteger active;

    public JobProcessor(JobExecutionStore store, RedissonClient redisson, ObjectMapper objectMapper,
                        WorkerProperties properties, MeterRegistry meters, List<JobHandler> handlers) {
        this.store = store;
        this.redisson = redisson;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.meters = meters;
        // toMap fails fast if two handlers claim the same type
        this.handlers = handlers.stream().collect(Collectors.toMap(JobHandler::type, Function.identity()));
        this.active = meters.gauge("orchestrix.worker.active", new AtomicInteger());
        log.info("Registered job handlers: {}", this.handlers.keySet());
    }

    public Result process(UUID jobId) {
        RLock lock = redisson.getLock("orchestrix:lock:job:" + jobId);
        // No lease time: Redisson's watchdog renews the lock while this process is alive
        if (!lock.tryLock()) {
            return store.isWaitingToRun(jobId) ? Result.BUSY : Result.SKIPPED;
        }
        try {
            var claim = retryOnConflict(() -> store.claim(jobId));
            if (claim.isEmpty()) {
                log.debug("Skipping job that is not waiting to run: id={}", jobId);
                return Result.SKIPPED;
            }
            execute(claim.get());
            return Result.DONE;
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private void execute(JobExecutionStore.Claim claim) {
        if (claim.correlationId() != null) {
            CorrelationIdContext.set(claim.correlationId());
        }
        try {
            JobHandler handler = handlers.get(claim.type());
            if (handler == null) {
                recordFailure(claim, "No handler registered for job type " + claim.type(), false);
                return;
            }
            run(handler, claim);
        } finally {
            CorrelationIdContext.clear();
        }
    }

    private void run(JobHandler handler, JobExecutionStore.Claim claim) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failed";
        active.incrementAndGet();
        Future<Object> execution = executor.submit(() -> {
            CorrelationIdContext.set(claim.correlationId());
            try {
                Map<String, JsonNode> inputs = new HashMap<>();
                for (var input : claim.inputs().entrySet()) {
                    inputs.put(input.getKey(), objectMapper.readTree(input.getValue()));
                }
                return handler.execute(new JobContext(claim.jobId(), claim.tenantId(), claim.type(),
                        objectMapper.readTree(claim.payload()), claim.attempt(), inputs));
            } finally {
                CorrelationIdContext.clear();
            }
        });
        long interval = properties.heartbeatInterval().toMillis();
        ScheduledFuture<?> heartbeat = heartbeats.scheduleAtFixedRate(
                () -> beat(claim, execution), interval, interval, TimeUnit.MILLISECONDS);
        try {
            Object result = execution.get(properties.executionTimeout().toMillis(), TimeUnit.MILLISECONDS);
            String json = result == null ? null : objectMapper.writeValueAsString(result);
            if (retryOnConflict(() -> store.complete(claim, json))) {
                outcome = "completed";
                meters.counter("orchestrix.jobs.completed").increment();
                log.info("Job completed: id={}, attempt={}", claim.jobId(), claim.attempt());
            } else {
                outcome = "discarded";
                log.info("Discarding result of superseded attempt: id={}, attempt={}", claim.jobId(), claim.attempt());
            }
        } catch (TimeoutException e) {
            execution.cancel(true);
            recordFailure(claim, "Attempt exceeded " + properties.executionTimeout(), true);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            recordFailure(claim, cause.toString(), !(cause instanceof NonRetryableJobException));
        } catch (JsonProcessingException e) {
            recordFailure(claim, "Result is not JSON serializable: " + e.getOriginalMessage(), false);
        } catch (CancellationException e) {
            outcome = "discarded";
            log.info("Attempt stopped because the job was cancelled or reassigned: id={}", claim.jobId());
        } catch (InterruptedException e) {
            // Shutting down: leave the job RUNNING so that stale-job recovery retries it
            execution.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running job " + claim.jobId(), e);
        } finally {
            heartbeat.cancel(false);
            active.decrementAndGet();
            // The type tag only ever holds registered handler types, which bounds its cardinality
            sample.stop(meters.timer("orchestrix.jobs.execution.time", "type", handler.type(), "outcome", outcome));
        }
    }

    private void beat(JobExecutionStore.Claim claim, Future<?> execution) {
        try {
            if (!store.heartbeat(claim)) {
                execution.cancel(true);
            }
        } catch (RuntimeException e) {
            // An exception would silently end the periodic task
            log.warn("Heartbeat failed for job {}: {}", claim.jobId(), e.getMessage());
        }
    }

    private void recordFailure(JobExecutionStore.Claim claim, String error, boolean retryable) {
        retryOnConflict(() -> {
            store.fail(claim, error, retryable);
            return null;
        });
    }

    /** Retries a transaction that lost an optimistic-locking race; it re-reads the job each time. */
    private static <T> T retryOnConflict(Supplier<T> transaction) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.get();
            } catch (OptimisticLockingFailureException e) {
                if (attempt == 5) {
                    throw e;
                }
            }
        }
    }

    @PreDestroy
    void shutdown() {
        heartbeats.shutdownNow();
        executor.shutdownNow();
    }
}
