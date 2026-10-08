package io.orchestrix.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"io.orchestrix"})
public class OrchestrixApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrchestrixApiApplication.class, args);
    }
}
