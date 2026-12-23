package io.orchestrix.api.config;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration
@EnableJpaRepositories(basePackages = "io.orchestrix.core")
@EntityScan(basePackages = "io.orchestrix.core")
public class JpaConfig {
}
