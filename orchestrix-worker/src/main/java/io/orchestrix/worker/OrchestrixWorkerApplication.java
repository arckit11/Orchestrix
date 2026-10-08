package io.orchestrix.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"io.orchestrix"})
public class OrchestrixWorkerApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrchestrixWorkerApplication.class, args);
    }
}
