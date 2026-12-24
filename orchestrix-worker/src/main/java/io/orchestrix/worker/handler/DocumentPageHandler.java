package io.orchestrix.worker.handler;

import io.orchestrix.core.document.DocumentStore;
import io.orchestrix.worker.document.Ocr;
import io.orchestrix.worker.document.PdfPages;
import io.orchestrix.worker.document.TextSummarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Processes one page of an uploaded PDF: its text (by character recognition if the page is a scan)
 * and a preview image. Safe to run more than once for the same page.
 */
@Component
public class DocumentPageHandler implements JobHandler {

    public static final String TYPE = "document.page";

    private static final int MIN_TEXT = 20;
    private static final int MAX_TEXT = 20_000;
    private static final long MAX_DELAY_MS = 30_000;

    private final DocumentStore documents;
    private final Ocr ocr;

    public DocumentPageHandler(DocumentStore documents, Ocr ocr) {
        this.documents = documents;
        this.ocr = ocr;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Object execute(JobContext context) throws Exception {
        UUID documentId = UUID.fromString(context.payload().path("documentId").asText());
        int page = context.payload().path("page").asInt();
        byte[] content = documents.content(documentId, context.tenantId())
                .orElseThrow(() -> new NonRetryableJobException("Document not found"));

        try (PDDocument pdf = Loader.loadPDF(content)) {
            if (page < 1 || page > pdf.getNumberOfPages()) {
                throw new NonRetryableJobException("The document has no page " + page);
            }
            documents.savePreview(documentId, page, PdfPages.preview(pdf, page));

            String text = PdfPages.text(pdf, page);
            String source = "text";
            if (text.strip().length() < MIN_TEXT) {
                Optional<String> recognised = ocr.read(PdfPages.renderForOcr(pdf, page));
                source = recognised.isPresent() ? "ocr" : "unreadable";
                text = recognised.orElse(text);
            }
            // Optional pause, so that a demonstration is slow enough to watch and interrupt
            Thread.sleep(Math.clamp(context.payload().path("delayMs").asLong(), 0, MAX_DELAY_MS));

            text = clean(text);
            return Map.of("page", page, "source", source, "words", TextSummarizer.countWords(text), "text", text);
        }
    }

    /** PostgreSQL can not store the NUL characters that some PDFs contain. */
    private static String clean(String text) {
        String cleaned = text.replace("\r", "").replaceAll("[\\p{Cntrl}&&[^\n\t]]", " ").strip();
        return cleaned.length() <= MAX_TEXT ? cleaned : cleaned.substring(0, MAX_TEXT);
    }
}
