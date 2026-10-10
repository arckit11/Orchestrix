package io.orchestrix.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables Spring task scheduling for periodic background components (e.g., OutboxPublisher).
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
