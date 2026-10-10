package io.orchestrix.api.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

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
     * Maximum publication attempts before marking an event FAILED.
     */
    private int maxAttempts = 5;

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
