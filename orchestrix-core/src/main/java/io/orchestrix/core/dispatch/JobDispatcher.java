package io.orchestrix.core.dispatch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.common.util.CorrelationIdContext;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

/**
 * Writes job events to the transactional outbox. Must be called inside the transaction that
 * changes the job, so that the state change and the event commit or roll back together.
 */
@Component
public class JobDispatcher {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public JobDispatcher(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent enqueue(Job job, String eventType) {
        // Not getOrGenerate(): that would leave the id bound to a long-lived scheduler thread
        String correlationId = job.getCorrelationId() != null ? job.getCorrelationId()
                : Objects.requireNonNullElseGet(CorrelationIdContext.get(), () -> UUID.randomUUID().toString());
        JobSubmittedEvent event = JobSubmittedEvent.fromJob(job, correlationId, eventType);
        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize " + eventType + " event for job " + job.getId(), e);
        }
        return outboxEventRepository.save(OutboxEvent.builder()
                .id(UUID.randomUUID())
                .aggregateType("JOB")
                .aggregateId(job.getId())
                .eventType(eventType)
                .payload(payload)
                .status(OutboxStatus.PENDING)
                .build());
    }
}
