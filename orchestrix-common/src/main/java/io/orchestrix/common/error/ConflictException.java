package io.orchestrix.common.error;

/**
 * Thrown when an operation encounters an idempotency conflict or invalid concurrent state.
 */
public class ConflictException extends OrchestrixException {
    public ConflictException(String message) {
        super(ErrorCode.IDEMPOTENCY_CONFLICT, message);
    }

    public ConflictException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
