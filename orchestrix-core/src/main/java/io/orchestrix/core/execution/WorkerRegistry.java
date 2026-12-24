package io.orchestrix.core.execution;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** The workers that have reported in recently. Ages are measured by the database clock. */
@Repository
public class WorkerRegistry {

    public record Worker(String id, Instant startedAt, Instant lastSeenAt, long silentMillis,
                         boolean crashRequested) {
    }

    private final JdbcClient jdbc;

    public WorkerRegistry(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if someone has asked this worker to crash */
    public boolean heartbeat(String id) {
        return jdbc.sql("""
                        INSERT INTO workers (id, started_at, last_seen_at)
                        VALUES (?, clock_timestamp(), clock_timestamp())
                        ON CONFLICT (id) DO UPDATE SET last_seen_at = clock_timestamp()
                        RETURNING crash_requested""")
                .param(id).query(Boolean.class).single();
    }

    /** For a worker that is shutting down normally. */
    public void remove(String id) {
        jdbc.sql("DELETE FROM workers WHERE id = ?").param(id).update();
    }

    public void prune(Duration silentFor) {
        jdbc.sql("DELETE FROM workers WHERE last_seen_at < clock_timestamp() - make_interval(secs => ?)")
                .param((double) silentFor.toSeconds()).update();
    }

    /** @return false if there is no such worker */
    public boolean requestCrash(String id) {
        return jdbc.sql("UPDATE workers SET crash_requested = TRUE WHERE id = ?").param(id).update() == 1;
    }

    /** Called before carrying a crash out, so that a restarted worker with the same id does not repeat it. */
    public void clearCrashRequest(String id) {
        jdbc.sql("UPDATE workers SET crash_requested = FALSE WHERE id = ?").param(id).update();
    }

    public List<Worker> list() {
        return jdbc.sql("""
                        SELECT id, started_at, last_seen_at, crash_requested,
                               (EXTRACT(EPOCH FROM clock_timestamp() - last_seen_at) * 1000)::BIGINT AS silent
                          FROM workers ORDER BY started_at, id""")
                .query((rs, row) -> new Worker(rs.getString("id"), rs.getTimestamp("started_at").toInstant(),
                        rs.getTimestamp("last_seen_at").toInstant(), rs.getLong("silent"),
                        rs.getBoolean("crash_requested")))
                .list();
    }
}
