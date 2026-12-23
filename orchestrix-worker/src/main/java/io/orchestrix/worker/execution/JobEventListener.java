package io.orchestrix.worker.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.core.event.JobSubmittedEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/** Consumes job events. The offset is committed only after the outcome is in the database. */
@Component
public class JobEventListener {

    private final JobProcessor processor;
    private final ObjectMapper objectMapper;

    public JobEventListener(JobProcessor processor, ObjectMapper objectMapper) {
        this.processor = processor;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${orchestrix.kafka.topics.jobs}",
            groupId = "${orchestrix.kafka.consumer-group}",
            concurrency = "${orchestrix.worker.concurrency:6}")
    public void onJobEvent(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        if (processor.process(jobId(record.value())) == JobProcessor.Result.BUSY) {
            acknowledgment.nack(Duration.ofSeconds(2));
        } else {
            acknowledgment.acknowledge();
        }
    }

    private UUID jobId(String value) {
        try {
            return objectMapper.readValue(value, JobSubmittedEvent.class).jobId();
        } catch (JsonProcessingException | IllegalArgumentException | NullPointerException e) {
            throw new InvalidJobEventException("Unreadable job event", e);
        }
    }
}
