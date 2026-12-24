package io.orchestrix.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.document.SamplePdf;
import io.orchestrix.core.execution.WorkerRegistry;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "orchestrix.demo.enabled=true",
        "orchestrix.security.enabled=true",
        "orchestrix.security.admin-api-key=admin-key",
        "orchestrix.security.tenant-api-keys=docs-a:a-key,docs-b:b-key"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DocumentIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired WorkerRegistry workers;

    @Test
    @DisplayName("The sample document has nine pages, the last one a picture")
    void sample() throws Exception {
        try (var pdf = Loader.loadPDF(SamplePdf.create())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(9);
            var stripper = new org.apache.pdfbox.text.PDFTextStripper();
            stripper.setStartPage(9);
            assertThat(stripper.getText(pdf)).isBlank();
        }
    }

    @Test
    @DisplayName("An upload becomes one job per page plus a report, visible only to its tenant")
    void upload() throws Exception {
        String body = mvc.perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "handbook.pdf", "application/pdf", SamplePdf.create()))
                        .header("X-API-Key", "a-key"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = objectMapper.readTree(body).path("id").asText();

        mvc.perform(get("/api/v1/documents/" + id).header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$.tenantId").value("docs-a"))
                .andExpect(jsonPath("$.filename").value("handbook.pdf"))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.pages.length()").value(9))
                .andExpect(jsonPath("$.pages[0].status").value("CREATED"))
                .andExpect(jsonPath("$.pages[0].preview").value(false))
                .andExpect(jsonPath("$.report.status").value("CREATED"));
        mvc.perform(get("/api/v1/documents").header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].pagesDone").value(0));
        mvc.perform(get("/api/v1/documents").header("X-API-Key", "b-key")).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/api/v1/documents/" + id).header("X-API-Key", "b-key")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/" + id + "/text").header("X-API-Key", "b-key"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/" + id + "/pages/1/preview").header("X-API-Key", "a-key"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/" + id)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("A file that is not a PDF, or another tenant's name, is refused")
    void rejects() throws Exception {
        var text = new MockMultipartFile("file", "notes.pdf", "application/pdf", "not a pdf".getBytes());
        mvc.perform(multipart("/api/v1/documents").file(text).header("X-API-Key", "a-key"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("not a readable PDF")));
        mvc.perform(post("/api/v1/documents/sample?tenantId=docs-b").header("X-API-Key", "a-key"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Only the admin key can ask a worker to crash")
    void crash() throws Exception {
        workers.heartbeat("worker-test");

        mvc.perform(get("/api/v1/workers").header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$[0].id").value("worker-test"))
                .andExpect(jsonPath("$[0].alive").value(true));
        mvc.perform(post("/api/v1/workers/worker-test/crash").header("X-API-Key", "a-key"))
                .andExpect(status().isForbidden());
        assertThat(workers.heartbeat("worker-test")).isFalse();

        mvc.perform(post("/api/v1/workers/worker-test/crash").header("X-API-Key", "admin-key"))
                .andExpect(status().isAccepted());
        assertThat(workers.heartbeat("worker-test")).isTrue();
        mvc.perform(post("/api/v1/workers/nobody/crash").header("X-API-Key", "admin-key"))
                .andExpect(status().isNotFound());
    }
}
