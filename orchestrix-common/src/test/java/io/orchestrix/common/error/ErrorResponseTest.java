package io.orchestrix.common.error;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorResponseTest {

    @Test
    void shouldCreateStructuredErrorResponse() {
        ErrorResponse response = ErrorResponse.of(
                ErrorCode.RESOURCE_NOT_FOUND,
                404,
                "Job with id 123 not found",
                "/api/v1/jobs/123"
        );

        assertThat(response.errorCode()).isEqualTo("ORCH-4040");
        assertThat(response.status()).isEqualTo(404);
        assertThat(response.error()).isEqualTo("Not Found");
        assertThat(response.message()).isEqualTo("Job with id 123 not found");
        assertThat(response.path()).isEqualTo("/api/v1/jobs/123");
        assertThat(response.timestamp()).isNotNull();
    }
}
