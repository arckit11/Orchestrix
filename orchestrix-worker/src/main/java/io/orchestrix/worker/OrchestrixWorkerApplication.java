package io.orchestrix.worker;

import io.orchestrix.worker.config.WorkerProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {"io.orchestrix"})
@EntityScan("io.orchestrix.core")
@EnableJpaRepositories("io.orchestrix.core")
@EnableConfigurationProperties(WorkerProperties.class)
@EnableScheduling
public class OrchestrixWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrchestrixWorkerApplication.class, args);
    }
}
