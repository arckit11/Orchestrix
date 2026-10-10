package io.orchestrix.core.outbox;

/**
 * Lifecycle states of an outbox event.
 *
 * <ul>
 *   <li>{@link #PENDING} - Persisted atomically with domain aggregate, awaiting publication to Kafka.</li>
 *   <li>{@link #PUBLISHED} - Successfully published and acknowledged by Kafka broker.</li>
 *   <li>{@link #FAILED} - Permanently failed or exhausted immediate retry attempts.</li>
 * </ul>
 */
public enum OutboxStatus {
    PENDING,
    PUBLISHED,
    FAILED
}
