package io.orchestrix.worker.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.orchestrix.worker.document.TextSummarizer;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Combines the results of all page jobs into the report. It runs after every page has completed. */
@Component
public class DocumentReportHandler implements JobHandler {

    public static final String TYPE = "document.report";

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Object execute(JobContext context) {
        List<JsonNode> pages = context.inputs().values().stream()
                .sorted(Comparator.comparingInt(page -> page.path("page").asInt()))
                .toList();
        if (pages.isEmpty()) {
            throw new NonRetryableJobException("No page results to combine");
        }
        List<String> texts = pages.stream().map(page -> page.path("text").asText()).toList();
        return Map.of(
                "pages", pages.size(),
                "words", pages.stream().mapToInt(page -> page.path("words").asInt()).sum(),
                "ocrPages", count(pages, "ocr"),
                "unreadablePages", count(pages, "unreadable"),
                "keywords", TextSummarizer.keywords(texts, 12),
                "summary", TextSummarizer.summary(texts, 5));
    }

    private static long count(List<JsonNode> pages, String source) {
        return pages.stream().filter(page -> source.equals(page.path("source").asText())).count();
    }
}
