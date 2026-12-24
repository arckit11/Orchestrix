package io.orchestrix.core.execution;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Which worker ran each attempt of a job and how it ended. A job only remembers its latest attempt;
 * this is what shows that work moved from a lost worker to another one.
 */
@Repository
public class AttemptLog {

    public enum Outcome {
        COMPLETED,
        FAILED,
        /** The worker stopped sending heartbeats. */
        LOST
    }

    /** {@code finishedAt} and {@code outcome} are null while running, and for cancelled attempts. */
    public record Attempt(UUID jobId, int attempt, String workerId, Instant startedAt, Instant finishedAt,
                          String outcome, String error) {
    }

    private final JdbcClient jdbc;

    public AttemptLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void started(UUID jobId, int attempt, String workerId) {
        jdbc.sql("""
                        INSERT INTO job_attempts (job_id, attempt, worker_id, started_at)
                        VALUES (?, ?, ?, clock_timestamp())
                        ON CONFLICT (job_id, attempt) DO UPDATE
                           SET worker_id = EXCLUDED.worker_id, started_at = EXCLUDED.started_at""")
                .params(jobId, attempt, workerId).update();
    }

    /** The first outcome recorded for an attempt stands. */
    public void finished(UUID jobId, int attempt, Outcome outcome, String error) {
        jdbc.sql("""
                        UPDATE job_attempts SET finished_at = clock_timestamp(), outcome = ?, error = ?
                         WHERE job_id = ? AND attempt = ? AND finished_at IS NULL""")
                .params(outcome.name(), error, jobId, attempt).update();
    }

    public List<Attempt> forWorkflow(UUID workflowId) {
        return jdbc.sql("""
                        SELECT a.* FROM job_attempts a JOIN jobs j ON j.id = a.job_id
                         WHERE j.workflow_id = ? ORDER BY a.started_at, a.attempt""")
                .param(workflowId)
                .query((rs, row) -> new Attempt(rs.getObject("job_id", UUID.class), rs.getInt("attempt"),
                        rs.getString("worker_id"), rs.getTimestamp("started_at").toInstant(),
                        instant(rs.getTimestamp("finished_at")), rs.getString("outcome"), rs.getString("error")))
                .list();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
