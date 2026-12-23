package io.orchestrix.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(scanBasePackages = {"io.orchestrix"}, exclude = UserDetailsServiceAutoConfiguration.class)
public class OrchestrixApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrchestrixApiApplication.class, args);
    }
}
