package io.orchestrix.core.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Explicit finite state machine for Orchestrix Jobs.
 *
 * <p>Centralizes all state transition invariants and validation rules.</p>
 *
 * <pre>
 * Valid Transitions:
 *   CREATED    → QUEUED, CANCELLED
 *   QUEUED     → RUNNING, CANCELLED
 *   RUNNING    → COMPLETED, FAILED, RETRYING, CANCELLED
 *   RETRYING   → QUEUED, FAILED, DEAD_LETTER
 *   FAILED     → RETRYING
 *   COMPLETED  → (terminal)
 *   CANCELLED  → (terminal)
 *   DEAD_LETTER→ (terminal)
 * </pre>
 */
public final class JobStateMachine {

    private static final Map<JobStatus, Set<JobStatus>> TRANSITIONS;
    private static final Set<JobStatus> TERMINAL_STATES = Collections.unmodifiableSet(
            EnumSet.of(JobStatus.COMPLETED, JobStatus.CANCELLED, JobStatus.DEAD_LETTER)
    );

    static {
        Map<JobStatus, Set<JobStatus>> map = new EnumMap<>(JobStatus.class);

        map.put(JobStatus.CREATED, Collections.unmodifiableSet(
                EnumSet.of(JobStatus.QUEUED, JobStatus.CANCELLED)
        ));

        map.put(JobStatus.QUEUED, Collections.unmodifiableSet(
                EnumSet.of(JobStatus.RUNNING, JobStatus.CANCELLED)
        ));

        map.put(JobStatus.RUNNING, Collections.unmodifiableSet(
                EnumSet.of(JobStatus.COMPLETED, JobStatus.FAILED, JobStatus.RETRYING, JobStatus.CANCELLED)
        ));

        map.put(JobStatus.RETRYING, Collections.unmodifiableSet(
                EnumSet.of(JobStatus.QUEUED, JobStatus.FAILED, JobStatus.DEAD_LETTER)
        ));

        map.put(JobStatus.FAILED, Collections.unmodifiableSet(
                EnumSet.of(JobStatus.RETRYING)
        ));

        map.put(JobStatus.COMPLETED, Collections.emptySet());
        map.put(JobStatus.CANCELLED, Collections.emptySet());
        map.put(JobStatus.DEAD_LETTER, Collections.emptySet());

        TRANSITIONS = Collections.unmodifiableMap(map);
    }

    private JobStateMachine() {
        // Utility / domain service class
    }

    /**
     * Determines whether a transition from one status to another is valid.
     *
     * @param from the source status
     * @param to   the target status
     * @return true if valid, false otherwise
     */
    public static boolean canTransition(JobStatus from, JobStatus to) {
        if (from == null || to == null || from == to) {
            return false;
        }
        Set<JobStatus> validTargets = TRANSITIONS.get(from);
        return validTargets != null && validTargets.contains(to);
    }

    /**
     * Returns an unmodifiable set of all valid target states from the given status.
     *
     * @param from the source status
     * @return set of reachable statuses
     */
    public static Set<JobStatus> getValidTargetStates(JobStatus from) {
        if (from == null) {
            return Collections.emptySet();
        }
        return TRANSITIONS.getOrDefault(from, Collections.emptySet());
    }

    /**
     * Checks if the given status is a terminal state with no outgoing transitions.
     */
    public static boolean isTerminal(JobStatus status) {
        return status != null && TERMINAL_STATES.contains(status);
    }

    /**
     * Checks if a job in the given status can be cancelled.
     */
    public static boolean isCancellable(JobStatus status) {
        return canTransition(status, JobStatus.CANCELLED);
    }

    /**
     * Executes a safe state transition on the job entity.
     *
     * @param job          the job aggregate
     * @param targetStatus the desired target status
     * @throws InvalidStateTransitionException if the transition is illegal
     */
    public static void transition(Job job, JobStatus targetStatus) {
        Objects.requireNonNull(job, "Job must not be null");
        Objects.requireNonNull(targetStatus, "Target status must not be null");

        JobStatus currentStatus = job.getStatus();
        if (!canTransition(currentStatus, targetStatus)) {
            throw new InvalidStateTransitionException(job.getId(), currentStatus, targetStatus);
        }

        job.setStatus(targetStatus);
    }
}
