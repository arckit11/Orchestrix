# Transactional Outbox Pattern in Orchestrix

## 1. Why Direct DB → Kafka Publishing Is Unsafe (The Dual-Write Problem)

A naive implementation of an asynchronous event-driven system often attempts to persist state to a relational database and publish an event to a message broker within the same business method:

```java
// ANTI-PATTERN: Dual-Write Hazard
@Transactional
public Job createJob(CreateJobRequest request) {
    Job job = jobRepository.save(new Job(...));
    kafkaTemplate.send("orchestrix.jobs", job.getId().toString(), payload);
    return job;
}
```

This pattern suffers from two fatal failure modes in distributed systems:

1. **Database Commits, Kafka Send Fails or Application Crashes Before Send:**
   The database transaction commits successfully. The application attempts to send to Kafka, but Kafka is down, a network partition occurs, or the JVM crashes.
   - **Result:** State exists in PostgreSQL (`Job` is stored), but no event reaches Kafka. Downstream workers never learn of the job, creating a "silent lost job" that is permanently stalled.

2. **Kafka Send Succeeds, Database Transaction Rolls Back:**
   If the Kafka send is performed inside the transaction before the commit, Kafka receives the event. However, an optimistic locking conflict, database constraint failure, or crash during commit rolls back the transaction.
   - **Result:** Kafka publishes the event to downstream workers, but PostgreSQL contains no corresponding job record (or an invalid phantom state). Workers attempt to process a job that does not exist in the database.

Distributed transactions (Two-Phase Commit / 2PC via XA) across PostgreSQL and Kafka are not supported by Kafka, incur high latency, and create severe availability bottlenecks.

---

## 2. The Transactional Outbox Pattern

To eliminate the dual-write hazard without distributed transactions, Orchestrix implements the **Transactional Outbox Pattern**:

```mermaid
flowchart TD
    subgraph Client Request
        C[Client] -->|POST /api/v1/jobs| S[JobService]
    end

    subgraph Atomic DB Transaction
        S -->|1. Begin Transaction| DB[(PostgreSQL)]
        S -->|2. INSERT| J[jobs table]
        S -->|3. INSERT| O[outbox_events table]
        S -->|4. Commit Transaction| DB
    end

    subgraph Asynchronous Publishing
        P[OutboxPublisher] -->|5. SELECT FOR UPDATE SKIP LOCKED| O
        P -->|6. ProducerRecord send| K[(Apache Kafka)]
        K -->|7. Broker ACK acks=all| P
        P -->|8. UPDATE status=PUBLISHED| O
    end
```

By persisting the domain entity (`Job`) and the publication intent (`OutboxEvent`) inside the **exact same ACID PostgreSQL transaction**, atomicity is guaranteed by the relational database engine:
- If the transaction commits, **both** the job and outbox record exist.
- If the transaction fails or aborts, **neither** exists. There is zero partial state.

The responsibility of event publishing is decoupled into an asynchronous, recoverable process (`OutboxPublisher`).

---

## 3. Outbox Table Schema

The outbox table is managed via Flyway migration `V2__create_outbox_events_table.sql`:

```sql
CREATE TABLE IF NOT EXISTS outbox_events (
    id              UUID            PRIMARY KEY,
    aggregate_type  VARCHAR(64)     NOT NULL,
    aggregate_id    UUID            NOT NULL,
    event_type      VARCHAR(64)     NOT NULL,
    payload         JSONB           NOT NULL,
    status          VARCHAR(32)     NOT NULL DEFAULT 'PENDING',
    attempts        INT             NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    published_at    TIMESTAMPTZ,

    CONSTRAINT chk_outbox_events_status CHECK (
        status IN ('PENDING', 'PUBLISHED', 'FAILED')
    )
);

CREATE INDEX idx_outbox_events_status_created_at
    ON outbox_events (status, created_at);

CREATE INDEX idx_outbox_events_aggregate
    ON outbox_events (aggregate_type, aggregate_id);
```

### Key Field Design Decisions:
- `aggregate_id`: Foreign key reference to aggregate root (`Job.id`).
- `payload`: Structured `JSONB` containing the versioned domain event contract (`JobSubmittedEvent`), avoiding runtime coupling to JPA entities.
- `status`: Lifecycle states (`PENDING`, `PUBLISHED`, `FAILED`).
- `attempts`: Monotonically incremented retry counter.
- `idx_outbox_events_status_created_at`: Composite index ensuring `O(log N)` polling performance for pending records sorted by arrival order.

---

## 4. Outbox Publisher Implementation

The `OutboxPublisher` runs on a configurable scheduled polling loop:

1. **Polling:** Periodically selects a batch of pending events:
   ```sql
   SELECT * FROM outbox_events
   WHERE status = 'PENDING'
   ORDER BY created_at ASC
   LIMIT :batchSize
   FOR UPDATE SKIP LOCKED;
   ```
2. **Publishing:** For each acquired row, publishes a `ProducerRecord` to Kafka topic `orchestrix.jobs` with:
   - **Key:** `aggregateId` (`jobId.toString()`) for consistent partition routing.
   - **Headers:** `X-Event-Type`, `X-Aggregate-Id`, and distributed tracing `X-Correlation-Id`.
   - **Payload:** Raw event JSON.
3. **Acknowledgment:** Waits for broker confirmation with `acks=all` (synchronous `CompletableFuture.get(5, TimeUnit.SECONDS)`).
4. **State Transition:** Updates the row status to `PUBLISHED` and sets `published_at = NOW()`.
5. **Retention:** Published rows are **not deleted immediately**. They are retained for auditing, traceability, and operational debugging.

---

## 5. Concurrency Strategy: `FOR UPDATE SKIP LOCKED`

When multiple API gateway or outbox publisher instances run concurrently in a clustered environment:
- Naive `SELECT ... WHERE status = 'PENDING'` leads to race conditions where multiple instances attempt to publish the identical outbox row.
- Table-level or row-level blocking locks (`FOR UPDATE`) cause thread contention and lock wait stalls.
- Orchestrix leverages PostgreSQL's **`FOR UPDATE SKIP LOCKED`**:
  - Worker instance A locks rows 1 through 50.
  - Worker instance B concurrently polling ignores rows locked by A and immediately selects rows 51 through 100 without blocking.
  - This provides lock-free horizontal scalability across publisher nodes.

---

## 6. Failure Recovery & Resiliency

| Failure Scenario | Behavior | State After Recovery |
| :--- | :--- | :--- |
| **PostgreSQL down during Job submission** | `JobService.createJob` fails; client receives HTTP 500 RFC 7807 problem details. | Zero state persisted. No orphan events. |
| **Exception after Job save, before Outbox save** | Database transaction rolls back completely. | Zero jobs, zero outbox events in database. |
| **Kafka broker unavailable** | `OutboxPublisher` catches broker exception, increments `attempts`, and leaves status `PENDING`. | Event remains in PostgreSQL. Retried automatically on subsequent poll cycles once Kafka recovers. |
| **Publisher crashes during Kafka send** | Broker may or may not have received event; outbox row remains `PENDING`. | Restarted publisher queries `PENDING` events and publishes to Kafka. |
| **Publisher crashes after Kafka send, before DB commit** | Event published to Kafka, but outbox status update was not committed. | Restarted publisher re-reads `PENDING` event and re-publishes to Kafka (**Duplicate publication**). |

---

## 7. Delivery Semantics: At-Least-Once Delivery

Because of the failure scenario where a message is acknowledged by Kafka but the application process crashes before committing the `PUBLISHED` status update to PostgreSQL, **the system guarantees at-least-once delivery, NOT exactly-once delivery**.

```
PostgreSQL Outbox + Apache Kafka = At-Least-Once Delivery
```

Any claim of "out-of-the-box exactly-once processing" in this architecture is architecturally false. Duplicate events can and will occur during network splits, JVM restarts, or broker re-elections.

---

## 8. Why Idempotency Will Be Required in Phase 4

Because duplicate events can arrive on the `orchestrix.jobs` topic, downstream worker consumers (scheduled for Phase 4) **must be designed to be idempotent**:
1. Every event includes a unique `eventId` and `jobId`.
2. Workers will record processed `eventId`s (or utilize Redis/PostgreSQL distributed locks and state transition checks).
3. If an event is received twice, the worker detects that the job has already transitioned past `CREATED` / `QUEUED` and safely discards or acknowledges the duplicate without repeating work.
