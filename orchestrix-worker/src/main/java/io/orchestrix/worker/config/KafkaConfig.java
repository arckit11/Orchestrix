package io.orchestrix.worker.config;

import io.orchestrix.worker.execution.InvalidJobEventException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic jobsTopic(@Value("${orchestrix.kafka.topics.jobs}") String name,
                              @Value("${orchestrix.kafka.partitions}") int partitions,
                              @Value("${orchestrix.kafka.replication-factor}") int replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas).build();
    }

    @Bean
    public NewTopic deadLetterTopic(@Value("${orchestrix.kafka.topics.jobs-dlq}") String name,
                                    @Value("${orchestrix.kafka.partitions}") int partitions,
                                    @Value("${orchestrix.kafka.replication-factor}") int replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas).build();
    }

    /**
     * Unreadable messages (poison pills) go straight to the dead-letter topic. Any other listener
     * error is infrastructure trouble, such as the database or Redis being down, so the message is
     * retried until it succeeds instead of being discarded.
     */
    @Bean
    public DefaultErrorHandler errorHandler(KafkaTemplate<String, String> kafkaTemplate,
                                            @Value("${orchestrix.kafka.topics.jobs-dlq}") String deadLetterTopic) {
        var recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (record, exception) -> new TopicPartition(deadLetterTopic, -1));
        var backOff = new ExponentialBackOff(1_000, 2.0);
        backOff.setMaxInterval(30_000);
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidJobEventException.class);
        return handler;
    }
}
