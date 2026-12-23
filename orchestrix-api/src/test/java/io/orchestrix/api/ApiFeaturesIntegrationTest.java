package io.orchestrix.api;

import com.jayway.jsonpath.JsonPath;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApiFeaturesIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JobRepository jobs;
    @Autowired OutboxEventRepository outbox;

    @BeforeEach
    void clean() {
        outbox.deleteAll();
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String read(ResultActions actions, String path) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), path);
    }

    @Test
    @DisplayName("Client mistakes are 4xx, not 500")
    void clientErrors() throws Exception {
        mvc.perform(get("/api/v1/nope")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/jobs")).andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/api/v1/jobs?sort=bogus")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/jobs").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType());
        postJson("/api/v1/jobs", "{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":{},\"maxAttempts\":0}")
                .andExpect(status().isBadRequest());
        postJson("/api/v1/jobs", "{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":\"" + "x".repeat(300_000) + "\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("An idempotency key creates one job; reusing it for another request conflicts")
    void idempotency() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":{\"a\":1,\"b\":2}}";
        var first = mvc.perform(post("/api/v1/jobs").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        // Same request with the payload fields reordered
        mvc.perform(post("/api/v1/jobs").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":{\"b\":2,\"a\":1}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(read(first, "$.id")));
        mvc.perform(post("/api/v1/jobs").header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":{\"a\":9}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ORCH-4090"));
        assertThat(outbox.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("A job scheduled for later is stored but not dispatched")
    void delayedJobIsNotDispatched() throws Exception {
        postJson("/api/v1/jobs", "{\"tenantId\":\"t\",\"type\":\"echo\",\"payload\":{},\"scheduledAt\":\""
                + Instant.now().plusSeconds(3600) + "\"}")
                .andExpect(status().isCreated());
        assertThat(outbox.count()).isZero();
    }

    @Test
    @DisplayName("Workflows dispatch only their root steps and can be cancelled")
    void workflow() throws Exception {
        var created = postJson("/api/v1/workflows", """
                {"tenantId":"t","name":"etl","steps":[
                  {"name":"extract","type":"echo","payload":{}},
                  {"name":"load","type":"echo","payload":{},"dependsOn":["extract"]}]}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.steps[1].dependsOn[0]").value("extract"));
        assertThat(outbox.count()).isEqualTo(1);

        String id = read(created, "$.id");
        mvc.perform(post("/api/v1/workflows/" + id + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.steps[0].status").value("CANCELLED"))
                .andExpect(jsonPath("$.steps[1].status").value("CANCELLED"));
        mvc.perform(post("/api/v1/workflows/" + id + "/cancel")).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Cycles, unknown dependencies and duplicate names are rejected")
    void invalidWorkflows() throws Exception {
        for (String steps : new String[]{
                "{\"name\":\"a\",\"type\":\"echo\",\"payload\":{},\"dependsOn\":[\"b\"]},{\"name\":\"b\",\"type\":\"echo\",\"payload\":{},\"dependsOn\":[\"a\"]}",
                "{\"name\":\"a\",\"type\":\"echo\",\"payload\":{},\"dependsOn\":[\"missing\"]}",
                "{\"name\":\"a\",\"type\":\"echo\",\"payload\":{}},{\"name\":\"a\",\"type\":\"echo\",\"payload\":{}}"}) {
            postJson("/api/v1/workflows", "{\"tenantId\":\"t\",\"name\":\"bad\",\"steps\":[" + steps + "]}")
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    @DisplayName("Schedules can be created, paused, resumed and deleted")
    void schedules() throws Exception {
        String name = "nightly-" + UUID.randomUUID();
        String body = "{\"tenantId\":\"t\",\"name\":\"" + name + "\",\"type\":\"echo\",\"payload\":{},"
                + "\"cron\":\"0 0 2 * * *\",\"timeZone\":\"Asia/Kolkata\"}";
        String id = read(postJson("/api/v1/schedules", body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.nextFireAt").isNotEmpty()), "$.id");
        postJson("/api/v1/schedules", body).andExpect(status().isConflict());
        postJson("/api/v1/schedules", body.replace(name, "x").replace("0 0 2 * * *", "nonsense"))
                .andExpect(status().isBadRequest());
        postJson("/api/v1/schedules", body.replace(name, "y").replace("Asia/Kolkata", "Mars/Base"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/schedules/" + id + "/pause")).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(post("/api/v1/schedules/" + id + "/resume")).andExpect(jsonPath("$.enabled").value(true));
        mvc.perform(get("/api/v1/schedules?tenantId=t")).andExpect(status().isOk());
        mvc.perform(delete("/api/v1/schedules/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/schedules/" + id)).andExpect(status().isNotFound());
    }
}
