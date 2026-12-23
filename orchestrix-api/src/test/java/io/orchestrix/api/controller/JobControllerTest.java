package io.orchestrix.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.api.security.SecurityConfig;
import io.orchestrix.api.dto.CreateJobRequest;
import io.orchestrix.api.dto.JobResponse;
import io.orchestrix.api.dto.JobSummaryResponse;
import io.orchestrix.api.dto.TransitionJobRequest;
import io.orchestrix.api.exception.GlobalExceptionHandler;
import io.orchestrix.api.service.JobService;
import io.orchestrix.common.error.ErrorCode;
import io.orchestrix.common.error.ResourceNotFoundException;
import io.orchestrix.core.domain.InvalidStateTransitionException;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = JobController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class JobControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private JobService jobService;

    @Test
    @DisplayName("POST /api/v1/jobs should create a job and return 201 Created")
    void shouldCreateJobSuccessfully() throws Exception {
        UUID id = UUID.randomUUID();
        CreateJobRequest request = new CreateJobRequest(
                "tenant-1",
                "email.send",
                Map.of("recipient", "alice@example.com"),
                JobPriority.HIGH,
                null
        );

        JobResponse response = new JobResponse(
                id,
                "tenant-1",
                "email.send",
                Map.of("recipient", "alice@example.com"),
                JobStatus.CREATED,
                JobPriority.HIGH,
                null,
                Instant.now(),
                Instant.now(),
                0L,
                0, 3, null, null, null, null, null
        );

        when(jobService.createJob(any(CreateJobRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.tenantId").value("tenant-1"))
                .andExpect(jsonPath("$.type").value("email.send"))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.version").value(0));
    }

    @Test
    @DisplayName("POST /api/v1/jobs should return 400 Bad Request with validation errors on invalid input")
    void shouldReturnBadRequestOnInvalidPayload() throws Exception {
        String invalidJson = "{\"priority\":\"NORMAL\"}";

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.path").value("/api/v1/jobs"))
                .andExpect(jsonPath("$.validationErrors").isArray())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("GET /api/v1/jobs/{id} should return 200 OK when job exists")
    void shouldGetJobById() throws Exception {
        UUID id = UUID.randomUUID();
        JobResponse response = new JobResponse(
                id,
                "tenant-1",
                "report.generate",
                Map.of("reportId", 123),
                JobStatus.CREATED,
                JobPriority.NORMAL,
                null,
                Instant.now(),
                Instant.now(),
                0L,
                0, 3, null, null, null, null, null
        );

        when(jobService.getJob(id)).thenReturn(response);

        mockMvc.perform(get("/api/v1/jobs/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.type").value("report.generate"));
    }

    @Test
    @DisplayName("GET /api/v1/jobs/{id} should return 404 Not Found when job does not exist")
    void shouldReturn404WhenJobNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobService.getJob(id)).thenThrow(new ResourceNotFoundException("Job not found: " + id));

        mockMvc.perform(get("/api/v1/jobs/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.errorCode").value(ErrorCode.RESOURCE_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.path").value("/api/v1/jobs/" + id))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("GET /api/v1/jobs should return paginated list of jobs")
    void shouldListJobsWithPagination() throws Exception {
        UUID id1 = UUID.randomUUID();
        JobSummaryResponse summary = new JobSummaryResponse(
                id1,
                "tenant-1",
                "email.send",
                JobStatus.CREATED,
                JobPriority.NORMAL,
                null,
                Instant.now(),
                Instant.now()
        );

        PageImpl<JobSummaryResponse> page = new PageImpl<>(List.of(summary), PageRequest.of(0, 20), 1);
        when(jobService.listJobs(any(), any(), any(), any(), any())).thenReturn(page);

        mockMvc.perform(get("/api/v1/jobs")
                        .param("page", "0")
                        .param("size", "20")
                        .param("status", "CREATED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id1.toString()))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    @DisplayName("POST /api/v1/jobs/{id}/transition should transition job and return 200 OK")
    void shouldTransitionJobSuccessfully() throws Exception {
        UUID id = UUID.randomUUID();
        TransitionJobRequest request = new TransitionJobRequest(JobStatus.QUEUED);

        JobResponse response = new JobResponse(
                id,
                "tenant-1",
                "email.send",
                Map.of(),
                JobStatus.QUEUED,
                JobPriority.NORMAL,
                null,
                Instant.now(),
                Instant.now(),
                1L,
                0, 3, null, null, null, null, null
        );

        when(jobService.transitionJob(id, JobStatus.QUEUED)).thenReturn(response);

        mockMvc.perform(post("/api/v1/jobs/{id}/transition", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    @DisplayName("POST /api/v1/jobs/{id}/transition should return 409 Conflict on illegal state transition")
    void shouldReturn409OnInvalidTransition() throws Exception {
        UUID id = UUID.randomUUID();
        TransitionJobRequest request = new TransitionJobRequest(JobStatus.RUNNING);

        when(jobService.transitionJob(id, JobStatus.RUNNING))
                .thenThrow(new InvalidStateTransitionException(id, JobStatus.COMPLETED, JobStatus.RUNNING));

        mockMvc.perform(post("/api/v1/jobs/{id}/transition", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()))
                .andExpect(jsonPath("$.message").value("Cannot transition job " + id + " from COMPLETED to RUNNING"));
    }

    @Test
    @DisplayName("POST /api/v1/jobs/{id}/transition should return 409 Conflict on optimistic locking conflict")
    void shouldReturn409OnOptimisticLockingConflict() throws Exception {
        UUID id = UUID.randomUUID();
        TransitionJobRequest request = new TransitionJobRequest(JobStatus.RUNNING);

        when(jobService.transitionJob(id, JobStatus.RUNNING))
                .thenThrow(new OptimisticLockingFailureException("Row was updated or deleted by another transaction"));

        mockMvc.perform(post("/api/v1/jobs/{id}/transition", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.errorCode").value(ErrorCode.OPTIMISTIC_LOCK_CONFLICT.getCode()))
                .andExpect(jsonPath("$.message").value("The resource was modified concurrently by another transaction. Please reload and retry."));
    }

    @Test
    @DisplayName("POST /api/v1/jobs/{id}/cancel should return 200 OK on successful cancellation")
    void shouldCancelJobSuccessfully() throws Exception {
        UUID id = UUID.randomUUID();
        JobResponse response = new JobResponse(
                id,
                "tenant-1",
                "email.send",
                Map.of(),
                JobStatus.CANCELLED,
                JobPriority.NORMAL,
                null,
                Instant.now(),
                Instant.now(),
                1L,
                0, 3, null, null, null, null, null
        );

        when(jobService.cancelJob(id)).thenReturn(response);

        mockMvc.perform(post("/api/v1/jobs/{id}/cancel", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    @DisplayName("POST /api/v1/jobs/{id}/cancel should return 409 Conflict when job is in non-cancellable state")
    void shouldReturn409OnConflictWhenCancellingCompletedJob() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobService.cancelJob(id)).thenThrow(new InvalidStateTransitionException(
                id,
                JobStatus.COMPLETED,
                JobStatus.CANCELLED
        ));

        mockMvc.perform(post("/api/v1/jobs/{id}/cancel", id))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.errorCode").value(ErrorCode.JOB_STATE_CONFLICT.getCode()))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Cannot cancel job '" + id + "' with status 'COMPLETED'")));
    }
}
