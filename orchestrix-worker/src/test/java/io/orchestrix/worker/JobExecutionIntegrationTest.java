package io.orchestrix.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.orchestrix.core.dispatch.JobDispatcher;
import io.orchestrix.core.document.DocumentStore;
import io.orchestrix.core.execution.AttemptLog;
import io.orchestrix.core.domain.Job;
import io.orchestrix.core.domain.JobPriority;
import io.orchestrix.core.domain.JobStatus;
import io.orchestrix.core.event.JobSubmittedEvent;
import io.orchestrix.core.outbox.OutboxEvent;
import io.orchestrix.core.outbox.OutboxEventRepository;
import io.orchestrix.core.outbox.OutboxStatus;
import io.orchestrix.core.repository.JobRepository;
import io.orchestrix.core.schedule.JobSchedule;
import io.orchestrix.core.schedule.JobScheduleRepository;
import io.orchestrix.core.workflow.JobDependency;
import io.orchestrix.core.workflow.JobDependencyRepository;
import io.orchestrix.core.workflow.Workflow;
import io.orchestrix.core.workflow.WorkflowRepository;
import io.orchestrix.core.workflow.WorkflowStatus;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class JobExecutionIntegrationTest extends WorkerIntegrationTestBase {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired JobRepository jobs;
    @Autowired OutboxEventRepository outbox;
    @Autowired WorkflowRepository workflows;
    @Autowired JobDependencyRepository dependencies;
    @Autowired JobScheduleRepository schedules;
    @Autowired JobDispatcher dispatcher;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttemptLog attempts;
    @Autowired DocumentStore documents;
    @Autowired ObjectMapper objectMapper;

    private ScheduledExecutorService relay;

    /** Stands in for the API's outbox publisher. */
    @BeforeEach
    void startRelay() {
        relay = Executors.newSingleThreadScheduledExecutor();
        relay.scheduleWithFixedDelay(() -> transaction.executeWithoutResult(status -> {
            for (OutboxEvent event : outbox.findPendingEventsForUpdate(50)) {
                if (!JobSubmittedEvent.DEAD_LETTER_EVENT_TYPE.equals(event.getEventType())) {
                    send(event);
                }
                event.markPublished(Instant.now());
                outbox.save(event);
            }
        }), 0, 50, TimeUnit.MILLISECONDS);
    }

    @AfterEach
    void stopRelay() throws InterruptedException {
        relay.shutdown();
        relay.awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("A dispatched job is executed once, even if its message is delivered twice")
    void executesOnce() {
        Job job = submit("test.record", 3);
        awaitStatus(job, JobStatus.COMPLETED);
        transaction.executeWithoutResult(status ->
                dispatcher.enqueue(jobs.findById(job.getId()).orElseThrow(), JobSubmittedEvent.EVENT_TYPE));
        Job marker = submit("test.record", 3);
        awaitStatus(marker, JobStatus.COMPLETED);

        await().atMost(WAIT).untilAsserted(() ->
                assertThat(outbox.countByStatus(OutboxStatus.PENDING)).isZero());
        assertThat(EXECUTIONS.stream().filter(job.getId()::equals)).hasSize(1);
        assertThat(reload(job).getResult()).contains("hello");
        assertThat(reload(job).getAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("A transient failure is retried until it succeeds")
    void retries() {
        Job job = submit("test.flaky", 3);
        awaitStatus(job, JobStatus.COMPLETED);
        assertThat(reload(job).getAttempts()).isEqualTo(2);
        assertThat(outcomes(job)).containsExactly("FAILED", "COMPLETED");
    }

    @Test
    @DisplayName("A page job can not read another tenant's document")
    void documentsAreTenantScoped() throws Exception {
        UUID documentId = UUID.randomUUID();
        Workflow workflow = new Workflow(UUID.randomUUID(), "owner", "private.pdf");
        byte[] pdf = pdf("Confidential figures that belong to somebody else.");
        transaction.executeWithoutResult(status -> {
            workflows.saveAndFlush(workflow);
            documents.insert(documentId, "owner", workflow.getId(), "private.pdf", 1, false, pdf);
        });
        Job snoop = transaction.execute(status -> {
            Job job = newJob("document.page", 1)
                    .payload("{\"documentId\":\"" + documentId + "\",\"page\":1}").build();
            job.markDispatched(Instant.now());
            Job saved = jobs.save(job);
            dispatcher.enqueue(saved, JobSubmittedEvent.EVENT_TYPE);
            return saved;
        });

        awaitStatus(snoop, JobStatus.FAILED);
        assertThat(reload(snoop).getResult()).isNull();
        assertThat(documents.previewPages(documentId)).isEmpty();
    }

    @Test
    @DisplayName("Exhausted retries dead-letter the job and record a DLQ event")
    void deadLetters() {
        Job job = submit("test.fail", 2);
        awaitStatus(job, JobStatus.DEAD_LETTER);
        assertThat(reload(job).getAttempts()).isEqualTo(2);
        assertThat(reload(job).getLastError()).contains("boom");
        assertThat(outbox.findByAggregateId(job.getId()))
                .extracting(OutboxEvent::getEventType)
                .contains(JobSubmittedEvent.DEAD_LETTER_EVENT_TYPE);
    }

    @Test
    @DisplayName("Permanent failures and unknown job types are not retried")
    void permanentFailure() {
        Job permanent = submit("test.permanent", 3);
        Job unknown = submit("no.such.type", 3);
        awaitStatus(permanent, JobStatus.FAILED);
        awaitStatus(unknown, JobStatus.FAILED);
        assertThat(reload(permanent).getAttempts()).isEqualTo(1);
        assertThat(reload(unknown).getLastError()).contains("No handler");
    }

    @Test
    @DisplayName("An attempt that exceeds the execution timeout is interrupted and counted as failed")
    void timesOut() {
        Job job = submit("test.block", 1);
        awaitStatus(job, JobStatus.DEAD_LETTER);
        assertThat(INTERRUPTED).contains(job.getId());
        assertThat(reload(job).getLastError()).contains("exceeded");
    }

    @Test
    @DisplayName("Cancelling a running job interrupts its handler and discards the result")
    void cancelsRunningJob() {
        Job job = submit("test.block", 3);
        await().atMost(WAIT).until(() -> EXECUTIONS.contains(job.getId()));
        transaction.executeWithoutResult(status -> jobs.findById(job.getId()).orElseThrow().cancel());

        await().atMost(WAIT).until(() -> INTERRUPTED.contains(job.getId()));
        assertThat(reload(job).getStatus()).isEqualTo(JobStatus.CANCELLED);
    }

    @Test
    @DisplayName("A job abandoned by a dead worker is recovered and run again")
    void recoversStaleJob() {
        Job job = newJob("test.record", 3).build();
        transaction.executeWithoutResult(status -> {
            job.markDispatched(Instant.now());
            job.transitionTo(JobStatus.QUEUED);
            job.startAttempt("dead-worker", Instant.now().minusSeconds(60));
            jobs.saveAndFlush(job);
            attempts.started(job.getId(), 1, "dead-worker");
        });
        awaitStatus(job, JobStatus.COMPLETED);
        assertThat(reload(job).getAttempts()).isEqualTo(2);
        assertThat(outcomes(job)).containsExactly("LOST", "COMPLETED");
    }

    @Test
    @DisplayName("Page jobs read a PDF and the report job combines their results")
    void documentPipeline() throws Exception {
        byte[] pdf = pdf("Lighthouses guide ships safely past dangerous rocks at night.",
                "Keepers once trimmed the lamps of lighthouses every single night.");
        UUID documentId = UUID.randomUUID();
        Workflow workflow = new Workflow(UUID.randomUUID(), "t", "lighthouses.pdf");
        Job report = transaction.execute(status -> {
            workflows.saveAndFlush(workflow);
            documents.insert(documentId, "t", workflow.getId(), "lighthouses.pdf", 2, false, pdf);
            Job combine = jobs.save(step(workflow, "report", "document.report",
                    "{\"documentId\":\"" + documentId + "\"}"));
            for (int page = 1; page <= 2; page++) {
                Job job = jobs.save(step(workflow, "page-" + page, "document.page",
                        "{\"documentId\":\"" + documentId + "\",\"page\":" + page + "}"));
                dependencies.save(new JobDependency(combine.getId(), job.getId()));
            }
            return combine;
        });

        awaitStatus(report, JobStatus.COMPLETED);
        JsonNode result = objectMapper.readTree(reload(report).getResult());
        assertThat(result.path("pages").asInt()).isEqualTo(2);
        assertThat(result.path("words").asInt()).isEqualTo(19);
        assertThat(result.path("keywords").findValuesAsText("word")).contains("lighthouses", "night");
        assertThat(result.path("summary")).hasSize(2);
        assertThat(documents.previewPages(documentId)).containsExactlyInAnyOrder(1, 2);
        assertThat(attempts.forWorkflow(workflow.getId())).hasSize(3)
                .allSatisfy(attempt -> assertThat(attempt.outcome()).isEqualTo("COMPLETED"));
    }

    @Test
    @DisplayName("A delayed job waits until it is due")
    void delayedJob() {
        Instant due = Instant.now().plusSeconds(3);
        Job job = transaction.execute(status -> jobs.save(newJob("test.record", 3).scheduledAt(due).build()));
        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(2))
                .until(() -> reload(job).getStatus() == JobStatus.CREATED);
        awaitStatus(job, JobStatus.COMPLETED);
        assertThat(reload(job).getUpdatedAt()).isAfterOrEqualTo(due);
    }

    @Test
    @DisplayName("Workflow steps run in dependency order and complete the workflow")
    void workflowSucceeds() {
        Workflow workflow = new Workflow(UUID.randomUUID(), "t", "ok");
        List<Job> steps = createChain(workflow, "test.record", "test.record", "test.record");

        await().atMost(WAIT).until(() ->
                workflows.findById(workflow.getId()).orElseThrow().getStatus() == WorkflowStatus.COMPLETED);
        assertThat(EXECUTIONS.stream().filter(id -> steps.stream().anyMatch(s -> s.getId().equals(id))))
                .containsExactlyElementsOf(steps.stream().map(Job::getId).toList());
    }

    @Test
    @DisplayName("A failed step fails the workflow and cancels the steps that depend on it")
    void workflowFails() {
        Workflow workflow = new Workflow(UUID.randomUUID(), "t", "broken");
        List<Job> steps = createChain(workflow, "test.permanent", "test.record", "test.record");

        await().atMost(WAIT).until(() ->
                workflows.findById(workflow.getId()).orElseThrow().getStatus() == WorkflowStatus.FAILED);
        assertThat(reload(steps.get(1)).getStatus()).isEqualTo(JobStatus.CANCELLED);
        assertThat(reload(steps.get(2)).getStatus()).isEqualTo(JobStatus.CANCELLED);
        assertThat(EXECUTIONS).doesNotContain(steps.get(1).getId(), steps.get(2).getId());
    }

    @Test
    @DisplayName("A due cron schedule creates and runs a job")
    void cronSchedule() {
        JobSchedule schedule = new JobSchedule(UUID.randomUUID(), "cron-tenant", "nightly", "test.record",
                "{}", JobPriority.NORMAL, "0 0 0 1 1 *", "UTC", 3);
        schedules.saveAndFlush(schedule);
        jdbc.update("update job_schedules set next_fire_at = now() - interval '1 second' where id = ?", schedule.getId());

        await().atMost(WAIT).until(() -> jobs.findByTenantIdAndStatus("cron-tenant", JobStatus.COMPLETED,
                org.springframework.data.domain.Pageable.unpaged()).getTotalElements() == 1);
        assertThat(schedules.findById(schedule.getId()).orElseThrow().getNextFireAt()).isAfter(Instant.now());
    }

    @Test
    @DisplayName("An unreadable message is moved to the dead-letter topic")
    void poisonPill() {
        String poison = "not-json-" + UUID.randomUUID();
        kafka.send("orchestrix.jobs", "k", poison);

        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlq-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("orchestrix.jobs.dlq"));
            await().atMost(WAIT).until(() -> {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    if (poison.equals(record.value())) {
                        return true;
                    }
                }
                return false;
            });
        }
    }

    private List<Job> createChain(Workflow workflow, String... types) {
        return transaction.execute(status -> {
            workflows.save(workflow);
            List<Job> steps = new java.util.ArrayList<>();
            for (int i = 0; i < types.length; i++) {
                steps.add(jobs.save(newJob(types[i], 1).workflowStep(workflow.getId(), "step" + i).build()));
                if (i > 0) {
                    dependencies.save(new JobDependency(steps.get(i).getId(), steps.get(i - 1).getId()));
                }
            }
            return steps;
        });
    }

    private List<String> outcomes(Job job) {
        return jdbc.queryForList("select outcome from job_attempts where job_id = ? order by attempt",
                String.class, job.getId());
    }

    private Job step(Workflow workflow, String name, String type, String payload) {
        return Job.builder().id(UUID.randomUUID()).tenantId("t").type(type).payload(payload)
                .workflowStep(workflow.getId(), name).build();
    }

    private static byte[] pdf(String... pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (String text : pages) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(50, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private Job.Builder newJob(String type, int maxAttempts) {
        return Job.builder().id(UUID.randomUUID()).tenantId("t").type(type)
                .payload("{\"greeting\":\"hello\"}").maxAttempts(maxAttempts);
    }

    private Job submit(String type, int maxAttempts) {
        return transaction.execute(status -> {
            Job job = newJob(type, maxAttempts).build();
            job.markDispatched(Instant.now());
            Job saved = jobs.save(job);
            dispatcher.enqueue(saved, JobSubmittedEvent.EVENT_TYPE);
            return saved;
        });
    }

    private void send(OutboxEvent event) {
        kafka.send("orchestrix.jobs", event.getAggregateId().toString(), event.getPayload()).join();
    }

    private Job reload(Job job) {
        return jobs.findById(job.getId()).orElseThrow();
    }

    private void awaitStatus(Job job, JobStatus status) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(reload(job).getStatus()).isEqualTo(status));
    }
}
