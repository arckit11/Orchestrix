package io.orchestrix.api.document;

import com.fasterxml.jackson.databind.JsonNode;
import io.orchestrix.core.domain.JobStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** What the API returns about documents. */
public final class DocumentViews {

    private DocumentViews() {
    }

    /** {@code outcome} is null while running, and for attempts stopped by a cancellation. */
    public record Attempt(int attempt, String workerId, Instant startedAt, Instant finishedAt, String outcome) {
    }

    /** {@code source} is how the text was read: text, ocr or unreadable. */
    public record Page(int page, UUID jobId, JobStatus status, String source, Integer words, boolean preview,
                       String error, List<Attempt> attempts) {
    }

    public record Report(UUID jobId, JobStatus status, String error, JsonNode result, List<Attempt> attempts) {
    }

    public record Detail(UUID id, String tenantId, UUID workflowId, String filename, long sizeBytes,
                         int pageCount, boolean slowMotion, Instant createdAt, String status,
                         List<Page> pages, Report report) {
    }
}
