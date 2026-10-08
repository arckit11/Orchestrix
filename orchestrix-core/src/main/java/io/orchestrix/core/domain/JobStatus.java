package io.orchestrix.core.domain;

/**
 * Finite state machine representing the lifecycle of an Orchestrix Job.
 *
 * <p>Valid transitions:</p>
 * <pre>
 *   CREATED    → QUEUED, CANCELLED
 *   QUEUED     → RUNNING, CANCELLED
 *   RUNNING    → COMPLETED, FAILED, CANCELLED
 *   FAILED     → RETRYING, DEAD_LETTER, CANCELLED
 *   RETRYING   → QUEUED, DEAD_LETTER, CANCELLED
 *   COMPLETED  → (terminal)
 *   CANCELLED  → (terminal)
 *   DEAD_LETTER→ (terminal)
 * </pre>
 */
public enum JobStatus {
    CREATED,
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    RETRYING,
    CANCELLED,
    DEAD_LETTER;

    /**
     * Determines whether a transition from this status to the target status is valid.
     */
    public boolean canTransitionTo(JobStatus target) {
        if (this == target) {
            return false;
        }
        return switch (this) {
            case CREATED -> target == QUEUED || target == CANCELLED;
            case QUEUED -> target == RUNNING || target == CANCELLED;
            case RUNNING -> target == COMPLETED || target == FAILED || target == CANCELLED;
            case FAILED -> target == RETRYING || target == DEAD_LETTER;
            case RETRYING -> target == QUEUED || target == DEAD_LETTER || target == CANCELLED;
            case COMPLETED, CANCELLED, DEAD_LETTER -> false;
        };
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == DEAD_LETTER;
    }

    /**
     * Returns true if the job is in a state where it can be cancelled.
     * Jobs in COMPLETED, FAILED, DEAD_LETTER, or CANCELLED cannot be cancelled.
     */
    public boolean isCancellable() {
        return this == CREATED || this == QUEUED || this == RUNNING || this == RETRYING;
    }
}
