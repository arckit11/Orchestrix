package io.orchestrix.worker.handler;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;
import java.util.UUID;

/**
 * Everything a handler needs to run one attempt. {@code attempt} starts at 1. {@code inputs} holds the
 * results of the workflow steps this job depends on, by step name.
 */
public record JobContext(UUID jobId, String tenantId, String type, JsonNode payload, int attempt,
                         Map<String, JsonNode> inputs) {
}
