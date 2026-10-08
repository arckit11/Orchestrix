package io.orchestrix.core.domain;

import io.orchestrix.common.error.ConflictException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobTest {

    private Job createDefaultJob() {
        return Job.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-test")
                .type("payment.process")
                .payload("{\"amount\":100}")
                .priority(JobPriority.NORMAL)
                .build();
    }

    @Nested
    @DisplayName("Job builder and invariants")
    class BuilderTests {

        @Test
        @DisplayName("Should build job with valid attributes and default CREATED status")
        void shouldBuildValidJob() {
            UUID id = UUID.randomUUID();
            Instant scheduledAt = Instant.now().plusSeconds(60);

            Job job = Job.builder()
                    .id(id)
                    .tenantId("tenant-alpha")
                    .type("report.generate")
                    .payload("{\"format\":\"pdf\"}")
                    .priority(JobPriority.HIGH)
                    .scheduledAt(scheduledAt)
                    .build();

            assertThat(job.getId()).isEqualTo(id);
            assertThat(job.getTenantId()).isEqualTo("tenant-alpha");
            assertThat(job.getType()).isEqualTo("report.generate");
            assertThat(job.getPayload()).isEqualTo("{\"format\":\"pdf\"}");
            assertThat(job.getStatus()).isEqualTo(JobStatus.CREATED);
            assertThat(job.getPriority()).isEqualTo(JobPriority.HIGH);
            assertThat(job.getScheduledAt()).isEqualTo(scheduledAt);
        }

        @Test
        @DisplayName("Should require non-null id")
        void shouldRequireId() {
            assertThatThrownBy(() -> Job.builder()
                    .tenantId("tenant-1")
                    .type("type-1")
                    .payload("{}")
                    .build())
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("Job id must not be null");
        }

        @Test
        @DisplayName("Should require non-null tenantId")
        void shouldRequireTenantId() {
            assertThatThrownBy(() -> Job.builder()
                    .id(UUID.randomUUID())
                    .type("type-1")
                    .payload("{}")
                    .build())
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("Job tenantId must not be null");
        }

        @Test
        @DisplayName("Should require non-null type")
        void shouldRequireType() {
            assertThatThrownBy(() -> Job.builder()
                    .id(UUID.randomUUID())
                    .tenantId("tenant-1")
                    .payload("{}")
                    .build())
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("Job type must not be null");
        }

        @Test
        @DisplayName("Should require non-null payload")
        void shouldRequirePayload() {
            assertThatThrownBy(() -> Job.builder()
                    .id(UUID.randomUUID())
                    .tenantId("tenant-1")
                    .type("type-1")
                    .build())
                    .isInstanceOf(NullPointerException.class)
                    .hasMessageContaining("Job payload must not be null");
        }
    }

    @Nested
    @DisplayName("State transitions")
    class TransitionTests {

        @Test
        @DisplayName("Should allow valid transitions along normal lifecycle")
        void shouldAllowValidLifecycleTransitions() {
            Job job = createDefaultJob();
            assertThat(job.getStatus()).isEqualTo(JobStatus.CREATED);

            job.transitionTo(JobStatus.QUEUED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);

            job.transitionTo(JobStatus.RUNNING);
            assertThat(job.getStatus()).isEqualTo(JobStatus.RUNNING);

            job.transitionTo(JobStatus.COMPLETED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.COMPLETED);
        }

        @Test
        @DisplayName("Should allow transition from RUNNING to FAILED then RETRYING")
        void shouldAllowFailureAndRetryTransitions() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);

            job.transitionTo(JobStatus.FAILED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);

            job.transitionTo(JobStatus.RETRYING);
            assertThat(job.getStatus()).isEqualTo(JobStatus.RETRYING);

            job.transitionTo(JobStatus.QUEUED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);
        }

        @Test
        @DisplayName("Should reject illegal state transitions with ConflictException")
        void shouldRejectIllegalTransitions() {
            Job job = createDefaultJob();

            // CREATED cannot jump directly to RUNNING
            assertThatThrownBy(() -> job.transitionTo(JobStatus.RUNNING))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Cannot transition job");

            // CREATED cannot jump directly to COMPLETED
            assertThatThrownBy(() -> job.transitionTo(JobStatus.COMPLETED))
                    .isInstanceOf(ConflictException.class);
        }

        @Test
        @DisplayName("Terminal states cannot transition anywhere")
        void shouldRejectTransitionsFromTerminalState() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.transitionTo(JobStatus.COMPLETED);

            assertThatThrownBy(() -> job.transitionTo(JobStatus.RUNNING))
                    .isInstanceOf(ConflictException.class);
        }
    }

    @Nested
    @DisplayName("Job cancellation business rules")
    class CancellationTests {

        @Test
        @DisplayName("Should cancel job when in CREATED state")
        void shouldCancelFromCreated() {
            Job job = createDefaultJob();
            job.cancel();
            assertThat(job.getStatus()).isEqualTo(JobStatus.CANCELLED);
        }

        @Test
        @DisplayName("Should cancel job when in QUEUED state")
        void shouldCancelFromQueued() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.cancel();
            assertThat(job.getStatus()).isEqualTo(JobStatus.CANCELLED);
        }

        @Test
        @DisplayName("Should cancel job when in RUNNING state")
        void shouldCancelFromRunning() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.cancel();
            assertThat(job.getStatus()).isEqualTo(JobStatus.CANCELLED);
        }

        @Test
        @DisplayName("RETRYING jobs cannot be cancelled directly")
        void shouldRejectCancellationOfRetryingJob() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.transitionTo(JobStatus.FAILED);
            job.transitionTo(JobStatus.RETRYING);

            assertThatThrownBy(job::cancel)
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("Cannot transition job");
        }

        @Test
        @DisplayName("COMPLETED jobs cannot be cancelled")
        void shouldRejectCancellationOfCompletedJob() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.transitionTo(JobStatus.COMPLETED);

            assertThatThrownBy(job::cancel)
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("Cannot transition job");
        }

        @Test
        @DisplayName("FAILED jobs cannot be cancelled")
        void shouldRejectCancellationOfFailedJob() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.transitionTo(JobStatus.FAILED);

            assertThatThrownBy(job::cancel)
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("Cannot transition job");
        }

        @Test
        @DisplayName("CANCELLED jobs cannot be cancelled again")
        void shouldRejectCancellationOfAlreadyCancelledJob() {
            Job job = createDefaultJob();
            job.cancel();

            assertThatThrownBy(job::cancel)
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("Cannot transition job");
        }

        @Test
        @DisplayName("DEAD_LETTER jobs cannot be cancelled")
        void shouldRejectCancellationOfDeadLetterJob() {
            Job job = createDefaultJob();
            job.transitionTo(JobStatus.QUEUED);
            job.transitionTo(JobStatus.RUNNING);
            job.transitionTo(JobStatus.FAILED);
            job.transitionTo(JobStatus.RETRYING);
            job.transitionTo(JobStatus.DEAD_LETTER);

            assertThatThrownBy(job::cancel)
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .hasMessageContaining("Cannot transition job");
        }
    }

    @Nested
    @DisplayName("Equality and identity")
    class EqualityTests {

        @Test
        void shouldBeEqualIfIdsMatch() {
            UUID id = UUID.randomUUID();
            Job job1 = Job.builder().id(id).tenantId("t1").type("type").payload("{}").build();
            Job job2 = Job.builder().id(id).tenantId("t2").type("diff").payload("[]").build();

            assertThat(job1).isEqualTo(job2);
            assertThat(job1.hashCode()).isEqualTo(job2.hashCode());
        }

        @Test
        void shouldNotBeEqualIfIdsDiffer() {
            Job job1 = Job.builder().id(UUID.randomUUID()).tenantId("t1").type("type").payload("{}").build();
            Job job2 = Job.builder().id(UUID.randomUUID()).tenantId("t1").type("type").payload("{}").build();

            assertThat(job1).isNotEqualTo(job2);
        }
    }
}
