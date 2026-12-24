package io.orchestrix.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Worker tuning.
 *
 * @param id                identifies this instance on the jobs it claims; defaults to a random value
 * @param heartbeatInterval how often a running job is marked alive
 * @param staleTimeout      silence after which a RUNNING job is treated as abandoned
 * @param executionTimeout  longest a single attempt may run; keep below Kafka's max.poll.interval.ms
 * @param retryBaseDelay    delay before the first retry, doubling after each attempt
 * @param retryMaxDelay     upper bound of the retry delay
 * @param schedulerBatch    rows handled per scheduler pass
 * @param lockTimeout       how long a dead worker's job lock survives it
 */
@ConfigurationProperties(prefix = "orchestrix.worker")
public record WorkerProperties(
        String id,
        @DefaultValue("10s") Duration heartbeatInterval,
        @DefaultValue("60s") Duration staleTimeout,
        @DefaultValue("4m") Duration executionTimeout,
        @DefaultValue("1s") Duration retryBaseDelay,
        @DefaultValue("5m") Duration retryMaxDelay,
        @DefaultValue("50") int schedulerBatch,
        @DefaultValue("30s") Duration lockTimeout
) {
    public WorkerProperties {
        if (id == null || id.isBlank()) {
            id = "worker-" + java.util.UUID.randomUUID().toString().substring(0, 8);
        }
        if (staleTimeout.compareTo(heartbeatInterval.multipliedBy(2)) < 0) {
            throw new IllegalArgumentException("orchestrix.worker.stale-timeout must be at least twice the heartbeat-interval");
        }
    }
}
