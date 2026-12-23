package io.orchestrix.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Standard structured API error response.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        Instant timestamp,
        int status,
        String error,
        String errorCode,
        String message,
        String path,
        List<ValidationError> validationErrors,
        Map<String, Object> details
) {
    public record ValidationError(String field, String message, Object rejectedValue) {}

    public static String defaultReasonPhrase(int status) {
        return switch (status) {
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 406 -> "Not Acceptable";
            case 409 -> "Conflict";
            case 415 -> "Unsupported Media Type";
            case 422 -> "Unprocessable Entity";
            case 500 -> "Internal Server Error";
            default -> "Error";
        };
    }

    public static ErrorResponse of(ErrorCode code, int status, String message, String path) {
        return new ErrorResponse(Instant.now(), status, defaultReasonPhrase(status), code.getCode(), message, path, null, null);
    }

    public static ErrorResponse of(ErrorCode code, int status, String error, String message, String path) {
        return new ErrorResponse(Instant.now(), status, error, code.getCode(), message, path, null, null);
    }

    public static ErrorResponse ofValidation(String path, List<ValidationError> errors) {
        return new ErrorResponse(
                Instant.now(),
                400,
                "Bad Request",
                ErrorCode.INVALID_REQUEST.getCode(),
                "Validation failed for one or more fields",
                path,
                errors,
                null
        );
    }
}
