package io.orchestrix.api.config;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration
@EnableJpaRepositories(basePackages = {"io.orchestrix.core.repository", "io.orchestrix.core.outbox"})
@EntityScan(basePackages = {"io.orchestrix.core.domain", "io.orchestrix.core.outbox"})
public class JpaConfig {
}
