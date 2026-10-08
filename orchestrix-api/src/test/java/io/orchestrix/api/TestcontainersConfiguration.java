package io.orchestrix.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared Testcontainers configuration providing a PostgreSQL container
 * for all integration tests in the orchestrix-api module.
 *
 * <p>The {@link ServiceConnection} annotation automatically configures
 * Spring Boot's datasource, Flyway, and JPA to use the container.</p>
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("orchestrix_test")
                .withUsername("test")
                .withPassword("test");
    }
}
