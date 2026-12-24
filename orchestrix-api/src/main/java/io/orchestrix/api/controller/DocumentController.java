package io.orchestrix.api.controller;

import io.orchestrix.api.document.DocumentService;
import io.orchestrix.api.document.DocumentViews;
import io.orchestrix.api.document.SamplePdf;
import io.orchestrix.api.security.ApiPrincipal;
import io.orchestrix.api.security.TenantAccess;
import io.orchestrix.core.document.DocumentStore;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/documents")
@Tag(name = "Documents", description = "PDFs processed page by page")
public class DocumentController {

    /** Where the admin key's uploads go when no tenant is named. */
    private static final String DEFAULT_TENANT = "demo";

    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, UUID>> upload(@RequestParam("file") MultipartFile file,
                                                    @RequestParam(required = false) String tenantId,
                                                    @RequestParam(defaultValue = "false") boolean slowMotion,
                                                    @AuthenticationPrincipal ApiPrincipal principal)
            throws IOException {
        return created(documents.create(owner(principal, tenantId), file.getOriginalFilename(),
                file.getBytes(), slowMotion));
    }

    @PostMapping("/sample")
    public ResponseEntity<Map<String, UUID>> sample(@RequestParam(required = false) String tenantId,
                                                    @RequestParam(defaultValue = "false") boolean slowMotion,
                                                    @AuthenticationPrincipal ApiPrincipal principal)
            throws IOException {
        return created(documents.create(owner(principal, tenantId), "library-handbook.pdf",
                SamplePdf.create(), slowMotion));
    }

    @GetMapping
    public List<DocumentStore.Document> list(@RequestParam(required = false) String tenantId,
                                             @AuthenticationPrincipal ApiPrincipal principal) {
        return documents.list(TenantAccess.scope(principal, tenantId));
    }

    @GetMapping("/{id}")
    public DocumentViews.Detail get(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        return documents.detail(visible(id, principal));
    }

    @GetMapping(value = "/{id}/pages/{page}/preview", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] preview(@PathVariable UUID id, @PathVariable int page,
                          @AuthenticationPrincipal ApiPrincipal principal) {
        visible(id, principal);
        return documents.preview(id, page);
    }

    @GetMapping("/{id}/text")
    public ResponseEntity<byte[]> text(@PathVariable UUID id, @AuthenticationPrincipal ApiPrincipal principal) {
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(documents.text(visible(id, principal)).getBytes(StandardCharsets.UTF_8));
    }

    private DocumentStore.Document visible(UUID id, ApiPrincipal principal) {
        DocumentStore.Document document = documents.find(id);
        TenantAccess.requireVisible(principal, document.tenantId(), "Document not found: " + id);
        return document;
    }

    private static String owner(ApiPrincipal principal, String requested) {
        String scoped = TenantAccess.scope(principal, requested == null || requested.isBlank() ? null : requested);
        return scoped != null ? scoped : DEFAULT_TENANT;
    }

    private static ResponseEntity<Map<String, UUID>> created(UUID id) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id));
    }
}
