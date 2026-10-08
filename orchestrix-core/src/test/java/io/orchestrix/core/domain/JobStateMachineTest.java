package io.orchestrix.core.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobStateMachineTest {

    private Job createJob(JobStatus status) {
        return Job.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-1")
                .type("batch.process")
                .payload("{\"key\":\"value\"}")
                .status(status)
                .priority(JobPriority.NORMAL)
                .build();
    }

    @Nested
    @DisplayName("Valid state transitions")
    class ValidTransitions {

        @ParameterizedTest(name = "{0} -> {1} is valid")
        @CsvSource({
                "CREATED, QUEUED",
                "CREATED, CANCELLED",
                "QUEUED, RUNNING",
                "QUEUED, CANCELLED",
                "RUNNING, COMPLETED",
                "RUNNING, FAILED",
                "RUNNING, RETRYING",
                "RUNNING, CANCELLED",
                "RETRYING, QUEUED",
                "RETRYING, FAILED",
                "RETRYING, DEAD_LETTER",
                "FAILED, RETRYING"
        })
        void shouldAllowAllValidTransitions(JobStatus from, JobStatus to) {
            assertThat(JobStateMachine.canTransition(from, to)).isTrue();
        }

        @Test
        @DisplayName("JobStateMachine.transition mutates entity on valid transition")
        void shouldMutateJobOnValidTransition() {
            Job job = createJob(JobStatus.CREATED);

            JobStateMachine.transition(job, JobStatus.QUEUED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);

            JobStateMachine.transition(job, JobStatus.RUNNING);
            assertThat(job.getStatus()).isEqualTo(JobStatus.RUNNING);

            JobStateMachine.transition(job, JobStatus.RETRYING);
            assertThat(job.getStatus()).isEqualTo(JobStatus.RETRYING);

            JobStateMachine.transition(job, JobStatus.FAILED);
            assertThat(job.getStatus()).isEqualTo(JobStatus.FAILED);

            JobStateMachine.transition(job, JobStatus.RETRYING);
            assertThat(job.getStatus()).isEqualTo(JobStatus.RETRYING);

            JobStateMachine.transition(job, JobStatus.DEAD_LETTER);
            assertThat(job.getStatus()).isEqualTo(JobStatus.DEAD_LETTER);
        }
    }

    @Nested
    @DisplayName("Invalid state transitions")
    class InvalidTransitions {

        @ParameterizedTest(name = "{0} -> {1} must be rejected")
        @CsvSource({
                "COMPLETED, RUNNING",
                "COMPLETED, FAILED",
                "CANCELLED, QUEUED",
                "DEAD_LETTER, RUNNING",
                "FAILED, COMPLETED",
                "FAILED, QUEUED",
                "FAILED, DEAD_LETTER",
                "FAILED, CANCELLED",
                "RETRYING, RUNNING",
                "RETRYING, CANCELLED",
                "RETRYING, COMPLETED",
                "CREATED, RUNNING",
                "CREATED, COMPLETED",
                "CREATED, FAILED",
                "QUEUED, COMPLETED",
                "QUEUED, RETRYING"
        })
        void shouldRejectInvalidTransitions(JobStatus from, JobStatus to) {
            assertThat(JobStateMachine.canTransition(from, to)).isFalse();
        }

        @ParameterizedTest
        @EnumSource(JobStatus.class)
        @DisplayName("Self transitions must always be rejected")
        void shouldRejectSelfTransitions(JobStatus status) {
            assertThat(JobStateMachine.canTransition(status, status)).isFalse();
        }

        @Test
        @DisplayName("JobStateMachine.transition throws InvalidStateTransitionException on invalid transition")
        void shouldThrowExceptionOnInvalidTransition() {
            Job completedJob = createJob(JobStatus.COMPLETED);

            assertThatThrownBy(() -> JobStateMachine.transition(completedJob, JobStatus.RUNNING))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .satisfies(ex -> {
                        InvalidStateTransitionException ste = (InvalidStateTransitionException) ex;
                        assertThat(ste.getFrom()).isEqualTo(JobStatus.COMPLETED);
                        assertThat(ste.getTo()).isEqualTo(JobStatus.RUNNING);
                        assertThat(ste.getJobId()).isEqualTo(completedJob.getId());
                    });
        }

        @Test
        @DisplayName("JobStateMachine.transition throws NullPointerException on null arguments")
        void shouldRejectNullArguments() {
            Job job = createJob(JobStatus.CREATED);

            assertThatThrownBy(() -> JobStateMachine.transition(null, JobStatus.QUEUED))
                    .isInstanceOf(NullPointerException.class);

            assertThatThrownBy(() -> JobStateMachine.transition(job, null))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    @DisplayName("Terminal and cancellability queries")
    class StateQueries {

        @Test
        void shouldIdentifyTerminalStates() {
            assertThat(JobStateMachine.isTerminal(JobStatus.COMPLETED)).isTrue();
            assertThat(JobStateMachine.isTerminal(JobStatus.CANCELLED)).isTrue();
            assertThat(JobStateMachine.isTerminal(JobStatus.DEAD_LETTER)).isTrue();

            assertThat(JobStateMachine.isTerminal(JobStatus.CREATED)).isFalse();
            assertThat(JobStateMachine.isTerminal(JobStatus.QUEUED)).isFalse();
            assertThat(JobStateMachine.isTerminal(JobStatus.RUNNING)).isFalse();
            assertThat(JobStateMachine.isTerminal(JobStatus.FAILED)).isFalse();
            assertThat(JobStateMachine.isTerminal(JobStatus.RETRYING)).isFalse();
            assertThat(JobStateMachine.isTerminal(null)).isFalse();
        }

        @Test
        void shouldIdentifyCancellableStates() {
            assertThat(JobStateMachine.isCancellable(JobStatus.CREATED)).isTrue();
            assertThat(JobStateMachine.isCancellable(JobStatus.QUEUED)).isTrue();
            assertThat(JobStateMachine.isCancellable(JobStatus.RUNNING)).isTrue();

            assertThat(JobStateMachine.isCancellable(JobStatus.RETRYING)).isFalse();
            assertThat(JobStateMachine.isCancellable(JobStatus.FAILED)).isFalse();
            assertThat(JobStateMachine.isCancellable(JobStatus.COMPLETED)).isFalse();
            assertThat(JobStateMachine.isCancellable(JobStatus.CANCELLED)).isFalse();
            assertThat(JobStateMachine.isCancellable(JobStatus.DEAD_LETTER)).isFalse();
            assertThat(JobStateMachine.isCancellable(null)).isFalse();
        }

        @Test
        void shouldReturnValidTargetStates() {
            assertThat(JobStateMachine.getValidTargetStates(JobStatus.CREATED))
                    .containsExactlyInAnyOrder(JobStatus.QUEUED, JobStatus.CANCELLED);

            assertThat(JobStateMachine.getValidTargetStates(JobStatus.FAILED))
                    .containsExactlyInAnyOrder(JobStatus.RETRYING);

            assertThat(JobStateMachine.getValidTargetStates(JobStatus.COMPLETED))
                    .isEmpty();
        }
    }
}
