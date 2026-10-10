package io.orchestrix.api.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka infrastructure configuration declaring topics and partition topology for Orchestrix.
 *
 * <p>Topics:
 * <ul>
 *   <li>{@code orchestrix.jobs} - Primary asynchronous event stream for job execution triggers.</li>
 *   <li>{@code orchestrix.jobs.dlq} - Dead-letter queue for unrecoverable worker failures (reserved for future phases).</li>
 * </ul>
 * </p>
 */
@Configuration
public class KafkaConfig {

    @Value("${orchestrix.kafka.topics.jobs:orchestrix.jobs}")
    private String jobsTopic;

    @Value("${orchestrix.kafka.topics.jobs-dlq:orchestrix.jobs.dlq}")
    private String jobsDlqTopic;

    @Value("${orchestrix.kafka.partitions:6}")
    private int partitions;

    @Value("${orchestrix.kafka.replication-factor:1}")
    private int replicationFactor;

    @Bean
    public NewTopic orchestrixJobsTopic() {
        return TopicBuilder.name(jobsTopic)
                .partitions(partitions)
                .replicas(replicationFactor)
                .build();
    }

    @Bean
    public NewTopic orchestrixJobsDlqTopic() {
        return TopicBuilder.name(jobsDlqTopic)
                .partitions(partitions)
                .replicas(replicationFactor)
                .build();
    }
}
