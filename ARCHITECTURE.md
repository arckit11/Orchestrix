# Orchestrix Architecture & Distributed Systems Blueprint

Orchestrix is a high-throughput, distributed job and workflow orchestration engine designed to accept asynchronous work, maintain reliable state machines, dispatch work over partitioned event logs, and coordinate horizontally scalable workers with strong durability guarantees.

---

## 1. System Topology & Distributed Context

The platform is designed around decoupled ingestion and execution topologies:

```mermaid
flowchart TD
    Client[API Clients / Services] -->|HTTP / REST| API[Orchestrix API Gateway Nodes]
    
    subgraph Storage & Coordination
        Postgres[(PostgreSQL 16\nACID State Store)]
        Kafka{{Apache Kafka\nPartitioned Job Log}}
        Redis[(Redis 7\nIdempotency & Locks)]
    end

    API -->|1. Persist State| Postgres
    API -->|2. Check Idempotency Key| Redis
    API -->|3. Publish Dispatch Event| Kafka

    subgraph Worker Pool
        Worker1[Worker Node 1]
        Worker2[Worker Node 2]
        WorkerN[Worker Node N]
    end

    Kafka -->|Consume Partitioned Tasks| Worker1
    Kafka -->|Consume Partitioned Tasks| Worker2
    Kafka -->|Consume Partitioned Tasks| WorkerN

    Worker1 <-->|Distributed Lock / Lease| Redis
    Worker1 -->|Update Job Transitions & Heartbeat| Postgres

    subgraph Observability
        Prometheus[Prometheus Server]
        Grafana[Grafana Dashboards]
    end

    API -.->|Metrics Scraping| Prometheus
    Worker1 -.->|Metrics Scraping| Prometheus
    Prometheus --> Grafana
```

### Component Roles
1. **Orchestrix API (`orchestrix-api`):**
   - Stateless HTTP entry point.
   - Handles authentication, request validation, idempotency verification, and job definition persistence.
   - Publishes job dispatch events to Kafka topics.
   - Scales horizontally behind standard Layer 7 load balancers (AWS ALB, Nginx, Envoy).

2. **Orchestrix Worker (`orchestrix-worker`):**
   - Independent background daemon running across worker instances.
   - Consumes task messages from Kafka consumer groups.
   - Acquires distributed leases/locks via Redis to prevent duplicate task execution.
   - Manages task timeouts, heartbeat renewals, retry backoffs, and terminal dead-lettering.
   - Scales horizontally based on Kafka partition count and queue lag.

3. **Storage & Messaging Infrastructure:**
   - **PostgreSQL 16:** Source of truth for job definitions, dependency graphs, audit logs, and execution attempts.
   - **Apache Kafka:** Durable, distributed commit log ensuring buffered, partitioned task delivery and consumer rebalancing.
   - **Redis 7:** Sub-millisecond distributed lock management (Redisson watchdog) and idempotency window validation.

---

## 2. Module Boundaries & Clean Architecture

The codebase enforces strict compile-time boundaries across four modules:

```
orchestrix-parent
 ├── orchestrix-common  (zero framework dependencies, error models, DTO contracts)
 ├── orchestrix-core    (domain models, state machine, repository interfaces, events)
 ├── orchestrix-api     (REST controllers, security, validation, OpenAPI, Spring Boot Web)
 └── orchestrix-worker  (Kafka consumers, execution engine, lock coordination, Spring Boot Worker)
```

```mermaid
graph TD
    api[orchestrix-api] --> core[orchestrix-core]
    worker[orchestrix-worker] --> core[orchestrix-core]
    core --> common[orchestrix-common]
    api --> common
    worker --> common
```

---

## 3. Job Lifecycle State Machine

Each job registered in Orchestrix transitions through an explicit, finite state machine:

```mermaid
stateDiagram-v2
    [*] --> PENDING: Job Ingestion
    PENDING --> QUEUED: Dispatched to Kafka
    PENDING --> CANCELLED: User Abort
    QUEUED --> RUNNING: Claimed by Worker
    QUEUED --> CANCELLED: Cancelled before pickup
    RUNNING --> COMPLETED: Execution Succeeded
    RUNNING --> FAILED: Exception / Timeout
    FAILED --> QUEUED: Retry Eligible (Backoff)
    FAILED --> DEAD_LETTERED: Max Retries Exhausted
    RUNNING --> DEAD_LETTERED: Non-retryable Fatal Error
    COMPLETED --> [*]
    CANCELLED --> [*]
    DEAD_LETTERED --> [*]
```

### State Definitions
- **`PENDING`**: Job entity persisted in PostgreSQL, awaiting dispatch confirmation.
- **`QUEUED`**: Published to Kafka dispatch topic; ready for consumption.
- **`RUNNING`**: Worker claimed the job partition, locked the job ID in Redis, and active execution is underway.
- **`COMPLETED`**: Execution finished successfully with output payload stored.
- **`FAILED`**: Attempt failed; eligible for automatic retry according to exponential backoff policy.
- **`DEAD_LETTERED`**: Maximum retry attempts exhausted or non-retryable error encountered. Routed to DLQ for manual inspection or alert escalation.
- **`CANCELLED`**: Cancelled by user or administrative action prior to completion.

---

## 4. Key Distributed Systems Guarantees

### 1. At-Least-Once Delivery & Idempotency
- Kafka provides at-least-once message delivery semantics.
- Network partitions or worker crashes during processing can result in duplicate message delivery.
- Orchestrix enforces **idempotent execution**:
  - Every job submission accepts an optional client-supplied `idempotencyKey`.
  - Redis caches idempotency keys during ingestion with a configurable TTL.
  - Workers verify execution attempt tokens and acquire distributed locks before invoking business handlers.

### 2. Distributed Locking & Split-Brain Prevention
- When multiple worker nodes compete for tasks or workflow step progression, concurrent execution on the same job entity is prevented using Redis Redisson distributed reentrant locks with lease renewal watchdogs.
- Database records use JPA `@Version` optimistic locking to reject stale concurrent database writes.

### 3. Outbox Pattern for Transactional Integrity
- When accepting an API request, job creation and event emission must not suffer from dual-write inconsistencies.
- Phase 2 introduces an Outbox table in PostgreSQL committed in the same database transaction as the job state, ensuring events are reliably published to Kafka even during broker downtime.

### 4. Exponential Backoff with Jitter
- Failed transient operations (network timeouts, rate limits) are scheduled with randomized jitter exponential backoff (`t = min(max_interval, base * 2^attempt + jitter)`) to prevent thundering herd spikes on downstream resources.

---

## 5. Observability & Telemetry Architecture

1. **Metrics (Micrometer / Prometheus):**
   - `orchestrix.jobs.submitted`: Total jobs ingested.
   - `orchestrix.jobs.completed`: Total jobs successfully finished.
   - `orchestrix.jobs.failed`: Total jobs failed, tagged by `errorCode` and `retryable`.
   - `orchestrix.jobs.execution.time`: Timer distribution for job durations.
   - `orchestrix.worker.active`: Gauge of active executing threads per worker instance.
   - `orchestrix.kafka.lag`: Consumer group lag per topic partition.

2. **Health Probes:**
   - Kubernetes/Docker liveness probe: `/actuator/health/liveness`
   - Readiness probe: `/actuator/health/readiness` (verifies PostgreSQL, Kafka, and Redis connectivity).

---

## 6. Architecture Tradeoffs Summary

| Design Decision | Chosen Approach | Alternative Considered | Rationale |
|---|---|---|---|
| Runtime Concurrency | Java 21 Virtual Threads | Project Reactor (WebFlux) | Drastically simpler stack traces, deterministic debugging, and native thread-per-task model with minimal memory footprint. |
| Ingestion / Processing Split | Decoupled API & Worker modules | Single monolithic app | Allows independent horizontal auto-scaling (API scales on HTTP requests; Workers scale on Kafka partition load and CPU). |
| Task Queue Broker | Apache Kafka | RabbitMQ / ActiveMQ | Kafka offers partitioned durable replayability, ordered topic partitions, and high-throughput durability under consumer backpressure. |
| Distributed Locking | Redis (Redisson) | Postgres row locks (`FOR UPDATE`) | Avoids exhausting database connection pool during long-running tasks. |
| Error Representation | Structured `ErrorResponse` (RFC 7807) | Ad-hoc error maps | Consistent, type-safe API error contract for upstream clients and monitoring. |
