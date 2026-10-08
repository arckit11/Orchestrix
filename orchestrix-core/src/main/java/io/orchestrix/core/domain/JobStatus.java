package io.orchestrix.core.domain;

/**
 * Finite state machine enumeration representing the lifecycle stages of an Orchestrix Job.
 *
 * <p>Transition rules are centralized in and enforced by {@link JobStateMachine}.</p>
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
        return JobStateMachine.canTransition(this, target);
    }

    /**
     * Returns true if this status is terminal (cannot transition to any other status).
     */
    public boolean isTerminal() {
        return JobStateMachine.isTerminal(this);
    }

    /**
     * Returns true if a job in this status can transition to CANCELLED.
     */
    public boolean isCancellable() {
        return JobStateMachine.isCancellable(this);
    }
}
