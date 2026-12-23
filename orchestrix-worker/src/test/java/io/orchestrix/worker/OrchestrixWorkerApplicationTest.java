package io.orchestrix.worker;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class OrchestrixWorkerApplicationTest extends WorkerIntegrationTestBase {

    @Autowired
    private TestRestTemplate http;

    @Test
    @DisplayName("Worker starts and serves readiness and metrics over HTTP")
    void servesManagementEndpoints() {
        assertThat(http.getForObject("/actuator/health/readiness", String.class)).contains("\"UP\"");
        assertThat(http.getForObject("/actuator/prometheus", String.class)).contains("orchestrix_worker_active");
    }
}
