package io.orchestrix.worker.presence;

import io.orchestrix.core.execution.WorkerRegistry;
import io.orchestrix.worker.config.WorkerProperties;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Reports this worker as alive once a second, for the dashboard. In demo mode it also carries out
 * a requested crash.
 */
@Component
public class WorkerPresence {

    private static final Logger log = LoggerFactory.getLogger(WorkerPresence.class);
    private static final Duration FORGET_AFTER = Duration.ofMinutes(2);

    private final WorkerRegistry registry;
    private final String workerId;
    private final boolean demo;

    public WorkerPresence(WorkerRegistry registry, WorkerProperties properties,
                          @Value("${orchestrix.demo.enabled:false}") boolean demo) {
        this.registry = registry;
        this.workerId = properties.id();
        this.demo = demo;
    }

    @Scheduled(fixedDelayString = "${orchestrix.worker.presence-interval-ms:1000}")
    public void report() {
        try {
            registry.prune(FORGET_AFTER);
            if (registry.heartbeat(workerId) && demo) {
                log.warn("Crash requested from the dashboard: halting {} without any cleanup", workerId);
                registry.clearCrashRequest(workerId);
                // Not exit(): shutdown hooks would release locks and finish work, unlike a real crash
                Runtime.getRuntime().halt(137);
            }
        } catch (RuntimeException e) {
            log.warn("Could not report presence: {}", e.getMessage());
        }
    }

    @PreDestroy
    void leave() {
        try {
            registry.remove(workerId);
        } catch (RuntimeException e) {
            log.debug("Could not remove worker registration", e);
        }
    }
}
