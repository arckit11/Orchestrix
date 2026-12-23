package io.orchestrix.worker;

import io.orchestrix.worker.handler.JobContext;
import io.orchestrix.worker.handler.JobHandler;
import io.orchestrix.worker.handler.NonRetryableJobException;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Real PostgreSQL, Kafka and Redis, shared by all worker tests, plus handlers that misbehave on demand. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "orchestrix.scheduler.fixed-delay=100",
        "orchestrix.worker.concurrency=3",
        "orchestrix.worker.heartbeat-interval=200ms",
        "orchestrix.worker.stale-timeout=2s",
        "orchestrix.worker.execution-timeout=3s",
        "orchestrix.worker.retry-base-delay=50ms"
})
@AutoConfigureObservability
@Import(WorkerIntegrationTestBase.TestHandlers.class)
abstract class WorkerIntegrationTestBase {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        KAFKA.start();
        REDIS.start();
    }

    /** Job ids in the order the test handlers ran them. */
    static final List<UUID> EXECUTIONS = new CopyOnWriteArrayList<>();
    static final List<UUID> INTERRUPTED = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("orchestrix.redis.address",
                () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    }

    @TestConfiguration
    static class TestHandlers {

        @Bean
        JobHandler record() {
            return handler("test.record", context -> {
                EXECUTIONS.add(context.jobId());
                return context.payload();
            });
        }

        @Bean
        JobHandler alwaysFails() {
            return handler("test.fail", context -> {
                EXECUTIONS.add(context.jobId());
                throw new IllegalStateException("boom");
            });
        }

        @Bean
        JobHandler failsOnce() {
            return handler("test.flaky", context -> {
                if (context.attempt() == 1) {
                    throw new IllegalStateException("transient");
                }
                return "ok";
            });
        }

        @Bean
        JobHandler permanent() {
            return handler("test.permanent", context -> {
                throw new NonRetryableJobException("bad input");
            });
        }

        @Bean
        JobHandler blocking() {
            return handler("test.block", context -> {
                EXECUTIONS.add(context.jobId());
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    INTERRUPTED.add(context.jobId());
                    throw e;
                }
                return null;
            });
        }

        private interface Body {
            Object run(JobContext context) throws Exception;
        }

        private static JobHandler handler(String type, Body body) {
            return new JobHandler() {
                @Override
                public String type() {
                    return type;
                }

                @Override
                public Object execute(JobContext context) throws Exception {
                    return body.run(context);
                }
            };
        }
    }
}
