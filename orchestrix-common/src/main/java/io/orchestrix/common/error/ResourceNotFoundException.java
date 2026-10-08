package io.orchestrix.common.error;

/**
 * Thrown when an expected entity or resource is not found.
 */
public class ResourceNotFoundException extends OrchestrixException {
    public ResourceNotFoundException(String message) {
        super(ErrorCode.RESOURCE_NOT_FOUND, message);
    }
}
