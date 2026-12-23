package io.orchestrix.api;

import io.orchestrix.core.outbox.OutboxEventRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "orchestrix.security.enabled=true",
        "orchestrix.security.admin-api-key=admin-key",
        "orchestrix.security.tenant-api-keys=acme:acme-key,globex:globex-key",
        "management.endpoints.web.exposure.include=health,info,prometheus"
})
@AutoConfigureMockMvc
@AutoConfigureObservability
@Import(TestcontainersConfiguration.class)
class SecurityIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired OutboxEventRepository outbox;

    private String createJob(String tenant, String key) throws Exception {
        String body = mvc.perform(post("/api/v1/jobs").header("X-API-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"" + tenant + "\",\"type\":\"echo\",\"payload\":{}}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.id");
    }

    @Test
    @DisplayName("Requests without a valid key are rejected")
    void requiresKey() throws Exception {
        mvc.perform(get("/api/v1/jobs")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ORCH-4010"));
        mvc.perform(get("/api/v1/jobs").header("X-API-Key", "wrong")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/jobs/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("A tenant key can only create, see and cancel its own jobs")
    void isolatesTenants() throws Exception {
        String id = createJob("acme", "acme-key");
        createJob("globex", "globex-key");

        mvc.perform(post("/api/v1/jobs").header("X-API-Key", "globex-key").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tenantId\":\"acme\",\"type\":\"echo\",\"payload\":{}}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/jobs/" + id).header("X-API-Key", "globex-key")).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/jobs/" + id + "/cancel").header("X-API-Key", "globex-key"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/jobs?tenantId=acme").header("X-API-Key", "globex-key"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/jobs").header("X-API-Key", "globex-key"))
                .andExpect(jsonPath("$.content[*].tenantId", everyItem(is("globex"))));
        mvc.perform(get("/api/v1/jobs/" + id).header("Authorization", "Bearer acme-key")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Manual state transitions and metrics need the admin key")
    void restrictsAdminOperations() throws Exception {
        String id = createJob("acme", "acme-key");
        String body = "{\"targetStatus\":\"CANCELLED\"}";

        mvc.perform(post("/api/v1/jobs/" + id + "/transition").header("X-API-Key", "acme-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/jobs/" + id + "/transition").header("X-API-Key", "admin-key")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());

        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus").header("X-API-Key", "acme-key")).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/prometheus").header("Authorization", "Bearer admin-key")).andExpect(status().isOk());
    }
}
