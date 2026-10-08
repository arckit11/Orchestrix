package io.orchestrix.worker;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OrchestrixWorkerApplicationTest {

    @Test
    @DisplayName("Worker context loads successfully")
    void contextLoads() {
        // Confirms worker spring context bootstraps with all configured components
    }
}
