package io.orchestrix.core.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class JobStatusTest {

    @Nested
    @DisplayName("State transition validation")
    class Transitions {

        @Test
        @DisplayName("CREATED can transition to QUEUED and CANCELLED only")
        void createdTransitions() {
            assertThat(JobStatus.CREATED.canTransitionTo(JobStatus.QUEUED)).isTrue();
            assertThat(JobStatus.CREATED.canTransitionTo(JobStatus.CANCELLED)).isTrue();
            assertThat(JobStatus.CREATED.canTransitionTo(JobStatus.RUNNING)).isFalse();
            assertThat(JobStatus.CREATED.canTransitionTo(JobStatus.COMPLETED)).isFalse();
        }

        @Test
        @DisplayName("QUEUED can transition to RUNNING and CANCELLED only")
        void queuedTransitions() {
            assertThat(JobStatus.QUEUED.canTransitionTo(JobStatus.RUNNING)).isTrue();
            assertThat(JobStatus.QUEUED.canTransitionTo(JobStatus.CANCELLED)).isTrue();
            assertThat(JobStatus.QUEUED.canTransitionTo(JobStatus.COMPLETED)).isFalse();
        }

        @Test
        @DisplayName("RUNNING can transition to COMPLETED, FAILED, RETRYING, and CANCELLED")
        void runningTransitions() {
            assertThat(JobStatus.RUNNING.canTransitionTo(JobStatus.COMPLETED)).isTrue();
            assertThat(JobStatus.RUNNING.canTransitionTo(JobStatus.FAILED)).isTrue();
            assertThat(JobStatus.RUNNING.canTransitionTo(JobStatus.RETRYING)).isTrue();
            assertThat(JobStatus.RUNNING.canTransitionTo(JobStatus.CANCELLED)).isTrue();
            assertThat(JobStatus.RUNNING.canTransitionTo(JobStatus.QUEUED)).isFalse();
        }

        @Test
        @DisplayName("FAILED can transition to RETRYING only")
        void failedTransitions() {
            assertThat(JobStatus.FAILED.canTransitionTo(JobStatus.RETRYING)).isTrue();
            assertThat(JobStatus.FAILED.canTransitionTo(JobStatus.DEAD_LETTER)).isFalse();
            assertThat(JobStatus.FAILED.canTransitionTo(JobStatus.CANCELLED)).isFalse();
            assertThat(JobStatus.FAILED.canTransitionTo(JobStatus.RUNNING)).isFalse();
        }

        @Test
        @DisplayName("RETRYING can transition to QUEUED, FAILED, and DEAD_LETTER only")
        void retryingTransitions() {
            assertThat(JobStatus.RETRYING.canTransitionTo(JobStatus.QUEUED)).isTrue();
            assertThat(JobStatus.RETRYING.canTransitionTo(JobStatus.FAILED)).isTrue();
            assertThat(JobStatus.RETRYING.canTransitionTo(JobStatus.DEAD_LETTER)).isTrue();
            assertThat(JobStatus.RETRYING.canTransitionTo(JobStatus.CANCELLED)).isFalse();
            assertThat(JobStatus.RETRYING.canTransitionTo(JobStatus.RUNNING)).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = JobStatus.class, names = {"COMPLETED", "CANCELLED", "DEAD_LETTER"})
        @DisplayName("Terminal states cannot transition to any other state")
        void terminalStatesCannotTransition(JobStatus terminal) {
            for (JobStatus target : JobStatus.values()) {
                assertThat(terminal.canTransitionTo(target)).isFalse();
            }
        }

        @ParameterizedTest
        @EnumSource(JobStatus.class)
        @DisplayName("Self-transitions are always invalid")
        void selfTransitionsAreInvalid(JobStatus status) {
            assertThat(status.canTransitionTo(status)).isFalse();
        }
    }

    @Nested
    @DisplayName("Terminal state identification")
    class TerminalStates {

        @Test
        void terminalStates() {
            assertThat(JobStatus.COMPLETED.isTerminal()).isTrue();
            assertThat(JobStatus.CANCELLED.isTerminal()).isTrue();
            assertThat(JobStatus.DEAD_LETTER.isTerminal()).isTrue();
        }

        @Test
        void nonTerminalStates() {
            assertThat(JobStatus.CREATED.isTerminal()).isFalse();
            assertThat(JobStatus.QUEUED.isTerminal()).isFalse();
            assertThat(JobStatus.RUNNING.isTerminal()).isFalse();
            assertThat(JobStatus.FAILED.isTerminal()).isFalse();
            assertThat(JobStatus.RETRYING.isTerminal()).isFalse();
        }
    }

    @Nested
    @DisplayName("Cancellability")
    class Cancellability {

        @Test
        void cancellableStates() {
            assertThat(JobStatus.CREATED.isCancellable()).isTrue();
            assertThat(JobStatus.QUEUED.isCancellable()).isTrue();
            assertThat(JobStatus.RUNNING.isCancellable()).isTrue();
        }

        @Test
        void nonCancellableStates() {
            assertThat(JobStatus.RETRYING.isCancellable()).isFalse();
            assertThat(JobStatus.COMPLETED.isCancellable()).isFalse();
            assertThat(JobStatus.FAILED.isCancellable()).isFalse();
            assertThat(JobStatus.CANCELLED.isCancellable()).isFalse();
            assertThat(JobStatus.DEAD_LETTER.isCancellable()).isFalse();
        }
    }
}
