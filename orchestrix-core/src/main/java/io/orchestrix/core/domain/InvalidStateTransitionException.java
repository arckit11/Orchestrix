package io.orchestrix.core.domain;

import io.orchestrix.common.error.ConflictException;
import io.orchestrix.common.error.ErrorCode;

import java.util.UUID;

/**
 * Domain exception thrown when an invalid job state transition is attempted.
 */
public class InvalidStateTransitionException extends ConflictException {

    private final JobStatus from;
    private final JobStatus to;
    private final UUID jobId;

    public InvalidStateTransitionException(JobStatus from, JobStatus to) {
        super(ErrorCode.JOB_STATE_CONFLICT, String.format("Illegal job state transition from %s to %s", from, to));
        this.from = from;
        this.to = to;
        this.jobId = null;
    }

    public InvalidStateTransitionException(UUID jobId, JobStatus from, JobStatus to) {
        super(ErrorCode.JOB_STATE_CONFLICT,
                to == JobStatus.CANCELLED
                        ? String.format("Cannot cancel job '%s' with status '%s'. Cannot transition job from %s to %s", jobId, from, from, to)
                        : String.format("Cannot transition job %s from %s to %s", jobId, from, to));
        this.from = from;
        this.to = to;
        this.jobId = jobId;
    }

    public JobStatus getFrom() {
        return from;
    }

    public JobStatus getTo() {
        return to;
    }

    public UUID getJobId() {
        return jobId;
    }
}
