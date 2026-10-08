package io.orchestrix.common.error;

/**
 * Base runtime exception for domain and business errors in Orchestrix.
 */
public class OrchestrixException extends RuntimeException {
    private final ErrorCode errorCode;

    public OrchestrixException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public OrchestrixException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
