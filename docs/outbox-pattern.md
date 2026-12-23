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

The `OutboxPublisher` runs on a configurable scheduled polling loop. Each batch runs in one
transaction, opened explicitly with a `TransactionTemplate` (calling a `@Transactional` method from
within the same bean would bypass the transaction).

1. **Polling:** Selects a batch of pending events:
   ```sql
   SELECT * FROM outbox_events
   WHERE status = 'PENDING'
   ORDER BY created_at ASC
   LIMIT :batchSize
   FOR UPDATE SKIP LOCKED;
   ```
2. **Publishing:** Sends each event to `orchestrix.jobs` (dead-letter events go to
   `orchestrix.jobs.dlq`):
   - **Key:** `jobId`, for consistent partition routing.
   - **Headers:** `X-Event-Type`, `X-Aggregate-Id`, `X-Correlation-Id`.
   - **Payload:** Event JSON.
3. **Acknowledgment:** Waits up to 5 seconds for the broker (`acks=all`).
4. **State transition:** Marks the event `PUBLISHED`, and the job `QUEUED` if it is still `CREATED`.
5. **Retention:** Published rows are kept for `orchestrix.outbox.publisher.retention` (7 days), then
   deleted.

---

## 5. Concurrency Strategy: `FOR UPDATE SKIP LOCKED`

When several publisher instances run, each locks its own batch until its transaction commits, and the
others skip those rows instead of waiting or publishing them again.

---

## 6. Failure Recovery & Resiliency

| Failure Scenario | Behavior | State After Recovery |
| :--- | :--- | :--- |
| **PostgreSQL down during job submission** | The client receives an HTTP 500. | Nothing persisted. |
| **Exception after job save, before outbox save** | The transaction rolls back. | No job, no event. |
| **Kafka broker unavailable** | The event stays `PENDING`, `attempts` is incremented, and the batch stops. There is no retry limit. | Published once Kafka recovers. |
| **Event can never be published** (too large, unserializable, invalid topic) | After `max-attempts` it is marked `FAILED` and logged as an error. Other events continue. | Needs an operator. |
| **Publisher crashes before Kafka acknowledges** | The row remains `PENDING`. | Published again. |
| **Publisher crashes after Kafka send, before DB commit** | The status update is lost. | **Duplicate publication**. |

---

## 7. Delivery Semantics: At-Least-Once

Because a message can be acknowledged by Kafka just before the process crashes and loses the
`PUBLISHED` update, delivery is **at-least-once, not exactly-once**.

---

## 8. How Workers Handle Duplicates

A worker takes a Redis lock on the job and starts an attempt only if the job is `CREATED` or `QUEUED`.
A duplicate message finds it `RUNNING` or finished and is acknowledged without doing anything. See
[ADR 0006](adr/0006-execution-reliability.md).
