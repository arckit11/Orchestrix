package io.orchestrix.api.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration properties governing the Transactional Outbox publisher.
 */
@Component
@ConfigurationProperties(prefix = "orchestrix.outbox.publisher")
public class OutboxProperties {

    /**
     * Whether the scheduled outbox publisher is enabled.
     */
    private boolean enabled = true;

    /**
     * Polling fixed delay interval in milliseconds.
     */
    private long fixedDelay = 1000L;

    /**
     * Maximum batch size of outbox events to process per polling cycle.
     */
    private int batchSize = 50;

    /**
     * Attempts before an event with a permanent publication error is marked FAILED.
     * Broker outages are retried without limit.
     */
    private int maxAttempts = 5;

    /**
     * How long published events are kept before cleanup.
     */
    private Duration retention = Duration.ofDays(7);

    public Duration getRetention() {
        return retention;
    }

    public void setRetention(Duration retention) {
        this.retention = retention;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getFixedDelay() {
        return fixedDelay;
    }

    public void setFixedDelay(long fixedDelay) {
        this.fixedDelay = fixedDelay;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }
}
