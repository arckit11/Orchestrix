package io.orchestrix.common.error;

/**
 * Standard error codes across Orchestrix services.
 */
public enum ErrorCode {
    INVALID_REQUEST("ORCH-4000", "The incoming request payload is invalid or malformed"),
    RESOURCE_NOT_FOUND("ORCH-4040", "The requested resource could not be found"),
    IDEMPOTENCY_CONFLICT("ORCH-4090", "Concurrent or conflicting execution detected for the same idempotency key"),
    JOB_STATE_CONFLICT("ORCH-4091", "Job state transition is invalid for the current status"),
    OPTIMISTIC_LOCK_CONFLICT("ORCH-4092", "Resource was updated by another concurrent transaction; please reload and retry"),
    RATE_LIMIT_EXCEEDED("ORCH-4290", "Rate limit or worker concurrency threshold exceeded"),
    INTERNAL_ERROR("ORCH-5000", "An unexpected internal server error occurred"),
    DEPENDENCY_FAILURE("ORCH-5020", "Downstream service, broker, or database communication failed");

    private final String code;
    private final String defaultDescription;

    ErrorCode(String code, String defaultDescription) {
        this.code = code;
        this.defaultDescription = defaultDescription;
    }

    public String getCode() {
        return code;
    }

    public String getDefaultDescription() {
        return defaultDescription;
    }
}
