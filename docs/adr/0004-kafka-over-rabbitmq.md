# ADR 0004: Event Streaming Infrastructure: Apache Kafka vs. RabbitMQ vs. PostgreSQL Queues

## Status
Accepted

## Context
Orchestrix is a distributed job and workflow orchestration platform requiring an asynchronous messaging backbone between the API gateway (job submission/state coordination) and worker execution pools.

The messaging backbone must satisfy:
1. **At-least-once delivery** from the transactional outbox publisher.
2. **Key-based ordering guarantees** so state transitions and commands for a given job are sequenced deterministically.
3. **Partitioned horizontal scalability** allowing worker pools to scale linearly without lock contention.
4. **Replayability & Event Log semantics** so future workers, audit engines, and workflow dispatchers can replay streams or rewind offsets during recovery.
5. **High sustained write throughput** to absorb job submission spikes under load.

We evaluated three architectural candidates:
1. **PostgreSQL-based queue** (e.g. `SKIP LOCKED` polling on `outbox_events` directly by workers).
2. **RabbitMQ** (traditional AMQP message broker with smart broker / dumb consumer semantics).
3. **Apache Kafka** (distributed append-only distributed commit log with consumer group partitions).

---

## Decision
We select **Apache Kafka** as the event streaming backbone for Orchestrix.

### Architectural Evaluation Matrix

| Criterion | PostgreSQL Queue (`SKIP LOCKED`) | RabbitMQ | Apache Kafka |
| :--- | :--- | :--- | :--- |
| **Primary Paradigm** | Relational table with polling | AMQP message broker (transient queue) | Distributed append-only partitioned log |
| **Ordering Guarantees** | Global or per-row lock; high index contention under scale | Per-queue FIFO; breaks if concurrent competing consumers read from one queue | **Per-partition strict FIFO** keyed by `jobId` across distributed consumer groups |
| **Throughput & Backpressure** | Limited by database connection pool and WAL disk writes (thousands/sec) | Medium-high (tens of thousands/sec); memory pressure when queues grow large | **High (hundreds of thousands/sec)**; sequential disk append, zero-copy reads |
| **Replay & Auditability** | Possible if rows retained, but bloats DB table and indexes | **No replay**: messages are deleted upon consumer ACK | **Native replay**: configurable retention window; consumer groups can reset offsets |
| **Consumer Scaling** | Workers poll DB directly; risks connection exhaustion and DB CPU starvation | Competing consumers on single queue destroy per-job FIFO ordering | **Consumer group partitions**: each partition assigned to exactly one worker instance in a group |
| **Operational Complexity** | Lowest (uses existing PostgreSQL database) | Medium (Erlang VM, clustering, mirror/quorum queues) | High (KRaft metadata management, JVM tuning, topic partition sizing) |

---

## Detailed Rationale

### 1. Partitioned FIFO Ordering Keyed by `jobId`
In Orchestrix, jobs progress through lifecycle states (`CREATED` → `QUEUED` → `RUNNING` → `COMPLETED` / `FAILED`). If multiple events for the same job are published, they must arrive at workers in strict temporal order.
- In RabbitMQ, multiple consumers competing on a shared queue dequeue messages concurrently, meaning `RUNNING` or `CANCELLED` could be processed before `CREATED` by different consumer threads.
- Kafka maps messages with the same partition key (`jobId`) to the **exact same partition**. Within a consumer group, each partition is consumed strictly sequentially by one consumer thread, preserving per-job FIFO ordering without global locking.

### 2. Decoupling Transactional Storage from Execution Throughput
While PostgreSQL with `FOR UPDATE SKIP LOCKED` works well for the local outbox publisher (as implemented in Phase 3), having 100+ distributed worker pods polling PostgreSQL directly would saturate the relational database with polling queries, table bloat, and connection pool exhaustion. Offloading execution events to Kafka shields PostgreSQL from worker polling load.

### 3. Log Replayability and Event Sourcing Extensibility
RabbitMQ deletes messages upon delivery acknowledgment. If a worker bug crashes an entire cluster, or if a new observability service or workflow dependency resolver is deployed retroactively, RabbitMQ cannot re-deliver historical messages. Kafka's log retention allows new consumer groups to replay events from arbitrary offsets or timestamps.

---

## Tradeoffs & Acknowledged Costs

1. **Operational Complexity:** Kafka introduces an external cluster dependency (brokers, storage directories, KRaft quorum). For minimal setups, this is heavier than a single PostgreSQL database.
2. **Partition Rebalancing Overhead:** Consumer group membership changes trigger partition rebalances (mitigated by cooperative sticky assignment strategies in modern Kafka).
3. **Partition Immutability:** Topic partition count cannot be decreased after creation and requires deliberate capacity planning (addressed in ADR 0005).

---

## Consequences
- **Positive:** Linear scalability, per-job FIFO ordering, stream replayability, and insulation of the primary transactional database from worker consumption traffic.
- **Negative:** Increased operational surface area; developers must run Kafka locally (supported via Docker Compose and Testcontainers).
