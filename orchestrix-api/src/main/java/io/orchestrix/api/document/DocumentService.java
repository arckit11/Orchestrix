package io.orchestrix.api.document;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.dto.CreateWorkflowRequest;
import io.orchestrix.api.service.WorkflowService;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.OrchestrixException;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.core.document.DocumentStore;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.execution.AttemptLog;
import io.orchestrix.core.repository.JobRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Turns an uploaded PDF into a workflow: one job for every page, then one that combines their results.
 */
@Service
public class DocumentService {

    static final int MAX_PAGES = 50;
    private static final String PAGE_JOB = "document.page";
    private static final String REPORT_JOB = "document.report";
    private static final String REPORT_STEP = "report";
    /** Pause per page in slow motion, long enough to watch and to crash a worker part way. */
    private static final int SLOW_MOTION_MS = 8_000;
    /** More than usual, so that repeated demonstration crashes do not dead-letter a page. */
    private static final int MAX_ATTEMPTS = 6;

    private final DocumentStore documents;
    private final WorkflowService workflows;
    private final JobRepository jobs;
    private final AttemptLog attempts;
    private final ObjectMapper objectMapper;

    public DocumentService(DocumentStore documents, WorkflowService workflows, JobRepository jobs,
                           AttemptLog attempts, ObjectMapper objectMapper) {
        this.documents = documents;
        this.workflows = workflows;
        this.jobs = jobs;
        this.attempts = attempts;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public UUID create(String tenantId, String filename, byte[] content, boolean slowMotion) {
        int pages = countPages(content);
        String name = cleanName(filename);
        UUID documentId = UUID.randomUUID();

        List<CreateWorkflowRequest.Step> steps = new ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            Map<String, Object> payload = Map.of("documentId", documentId.toString(), "page", page,
                    "delayMs", slowMotion ? SLOW_MOTION_MS : 0);
            steps.add(new CreateWorkflowRequest.Step("page-" + page, PAGE_JOB, payload, null, MAX_ATTEMPTS, null));
        }
        steps.add(new CreateWorkflowRequest.Step(REPORT_STEP, REPORT_JOB,
                Map.of("documentId", documentId.toString()), null, MAX_ATTEMPTS,
                IntStream.rangeClosed(1, pages).mapToObj(page -> "page-" + page).toList()));

        UUID workflowId = workflows.create(new CreateWorkflowRequest(tenantId, name, steps)).id();
        documents.insert(documentId, tenantId, workflowId, name, pages, slowMotion, content);
        return documentId;
    }

    public DocumentStore.Document find(UUID id) {
        return documents.find(id).orElseThrow(() -> new ResourceNotFoundException("Document not found: " + id));
    }

    public List<DocumentStore.Document> list(String tenantId) {
        return documents.list(tenantId, 30);
    }

    @Transactional(readOnly = true)
    public DocumentViews.Detail detail(DocumentStore.Document document) {
        List<Job> steps = jobs.findByWorkflowId(document.workflowId());
        Map<UUID, List<DocumentViews.Attempt>> history = attempts.forWorkflow(document.workflowId()).stream()
                .collect(Collectors.groupingBy(AttemptLog.Attempt::jobId, Collectors.mapping(
                        a -> new DocumentViews.Attempt(a.attempt(), a.workerId(), a.startedAt(), a.finishedAt(),
                                a.outcome()), Collectors.toList())));
        Set<Integer> previews = new HashSet<>(documents.previewPages(document.id()));

        List<DocumentViews.Page> pages = steps.stream()
                .filter(job -> PAGE_JOB.equals(job.getType()))
                .map(job -> {
                    int page = Integer.parseInt(job.getStepName().substring("page-".length()));
                    JsonNode result = read(job.getResult());
                    return new DocumentViews.Page(page, job.getId(), job.getStatus(),
                            result == null ? null : result.path("source").asText(),
                            result == null ? null : result.path("words").asInt(),
                            previews.contains(page), job.getLastError(),
                            history.getOrDefault(job.getId(), List.of()));
                })
                .sorted(Comparator.comparingInt(DocumentViews.Page::page))
                .toList();
        DocumentViews.Report report = steps.stream()
                .filter(job -> REPORT_JOB.equals(job.getType()))
                .findFirst()
                .map(job -> new DocumentViews.Report(job.getId(), job.getStatus(), job.getLastError(),
                        read(job.getResult()), history.getOrDefault(job.getId(), List.of())))
                .orElse(null);

        return new DocumentViews.Detail(document.id(), document.tenantId(), document.workflowId(),
                document.filename(), document.sizeBytes(), document.pageCount(), document.slowMotion(),
                document.createdAt(), document.status(), pages, report);
    }

    /** The text of every page processed so far, in order. */
    @Transactional(readOnly = true)
    public String text(DocumentStore.Document document) {
        return jobs.findByWorkflowId(document.workflowId()).stream()
                .filter(job -> PAGE_JOB.equals(job.getType()) && job.getResult() != null)
                .map(job -> read(job.getResult()))
                .sorted(Comparator.comparingInt(result -> result.path("page").asInt()))
                .map(result -> "--- Page " + result.path("page").asInt() + " ---\n" + result.path("text").asText())
                .collect(Collectors.joining("\n\n"));
    }

    public byte[] preview(UUID id, int page) {
        return documents.preview(id, page)
                .orElseThrow(() -> new ResourceNotFoundException("No preview for page " + page));
    }

    private JsonNode read(String json) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored result is not JSON", e);
        }
    }

    private static int countPages(byte[] content) {
        try (PDDocument pdf = Loader.loadPDF(content)) {
            int pages = pdf.getNumberOfPages();
            if (pages < 1 || pages > MAX_PAGES) {
                throw invalid("A document needs 1 to " + MAX_PAGES + " pages; this one has " + pages);
            }
            return pages;
        } catch (InvalidPasswordException e) {
            throw invalid("Password-protected PDFs are not supported");
        } catch (IOException e) {
            throw invalid("The file is not a readable PDF");
        }
    }

    /** The name is only ever displayed, never used as a path. */
    private static String cleanName(String filename) {
        String name = filename == null ? "" : filename.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            return "document.pdf";
        }
        return name.length() <= 200 ? name : name.substring(0, 200);
    }

    private static OrchestrixException invalid(String message) {
        return new OrchestrixException(ErrorCode.INVALID_REQUEST, message);
    }
}
