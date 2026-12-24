package io.orchestrix.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "orchestrix.security.enabled=true",
        "orchestrix.security.admin-api-key=admin-key",
        "orchestrix.security.tenant-api-keys=stats-a:a-key,stats-b:b-key"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DashboardIntegrationTest {

    @Autowired MockMvc mvc;

    @Test
    @DisplayName("The dashboard files are public and carry a content security policy")
    void servesDashboard() throws Exception {
        for (String path : new String[]{"/index.html", "/assets/app.js", "/assets/app.css", "/favicon.svg"}) {
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
        }
    }

    @Test
    @DisplayName("Identity, statistics and workflow lists are scoped to the caller's tenant")
    void scopesDashboardData() throws Exception {
        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/me").header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$.tenantId").value("stats-a"))
                .andExpect(jsonPath("$.admin").value(false));
        mvc.perform(get("/api/v1/me").header("X-API-Key", "admin-key")).andExpect(jsonPath("$.admin").value(true));
        // Demo mode is off unless asked for, so even the admin can not crash a worker
        mvc.perform(post("/api/v1/workers/any/crash").header("X-API-Key", "admin-key"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/workflows").header("X-API-Key", "a-key").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"stats-a","name":"wf","steps":[
                                  {"name":"one","type":"echo","payload":{}},
                                  {"name":"two","type":"echo","payload":{},"dependsOn":["one"]}]}"""))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/v1/stats").header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.byStatus.CREATED").value(2))
                .andExpect(jsonPath("$.createdPerHour.length()").value(24))
                .andExpect(jsonPath("$.createdPerHour[23].created").value(2));
        mvc.perform(get("/api/v1/stats").header("X-API-Key", "b-key")).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/stats?tenantId=stats-a").header("X-API-Key", "b-key"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/workflows").header("X-API-Key", "a-key"))
                .andExpect(jsonPath("$.content[0].name").value("wf"))
                .andExpect(jsonPath("$.content[0].totalSteps").value(2))
                .andExpect(jsonPath("$.content[0].completedSteps").value(0));
        mvc.perform(get("/api/v1/workflows").header("X-API-Key", "b-key"))
                .andExpect(jsonPath("$.totalElements").value(0));
    }
}
