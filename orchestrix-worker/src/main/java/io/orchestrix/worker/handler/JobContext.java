package io.orchestrix.worker.handler;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/** Everything a handler needs to run one attempt. {@code attempt} starts at 1. */
public record JobContext(UUID jobId, String tenantId, String type, JsonNode payload, int attempt) {
}
