# Orchestrix Architecture & Distributed System Design

## 1. System Overview

Orchestrix is a distributed job and workflow orchestration platform built with Java 21, Spring Boot 3.3.4, PostgreSQL, and Apache Kafka.

In **Phase 3 (Event-Driven Architecture & Transactional Outbox)**, the platform decouples the synchronous ingestion path from downstream asynchronous job distribution.

---

## 2. Phase 3 Architecture Diagram

```mermaid
flowchart LR
    subgraph Synchronous Ingestion Path
        Client([HTTP Client]) -->|POST /api/v1/jobs| API[JobController / API Gateway]
        API --> JobService[JobService]
        JobService -->|BEGIN TX| Postgres[(PostgreSQL)]
        Postgres --> Jobs[(jobs table)]
        Postgres --> Outbox[(outbox_events table)]
    end

    subgraph Asynchronous Event Streaming Path
        Outbox -->|FOR UPDATE SKIP LOCKED| Publisher[OutboxPublisher]
        Publisher -->|ProducerRecord acks=all| Kafka[(Apache Kafka Cluster)]
        Kafka --> JobsTopic[Topic: orchestrix.jobs]
    end

    subgraph Future Execution Engine
        JobsTopic -.->|Planned Phase 4| Workers[Distributed Worker Nodes]
    end
```

---

## 3. Path Separation: Synchronous vs. Asynchronous

### A. Synchronous Ingestion Path (Client → API → PostgreSQL)
1. **Client Submission:** The client issues an HTTP `POST /api/v1/jobs` request containing job type, priority, and JSON payload.
2. **Correlation ID Ingestion:** The `CorrelationIdFilter` captures `X-Correlation-Id` (or assigns a new UUID) and binds it to the logging MDC and `CorrelationIdContext`.
3. **Validation & State Initialization:** `JobService` validates domain constraints and initializes the `Job` entity in `CREATED` status.
4. **Atomic Transaction Boundary (`@Transactional`):**
   - The `Job` aggregate root is persisted to the `jobs` table.
   - A `JobSubmittedEvent` contract is constructed and persisted to the `outbox_events` table in `PENDING` status.
   - **Both inserts commit atomically** within PostgreSQL.
   - **Crucial Rule:** The synchronous HTTP transaction **never interacts with Kafka**. Kafka latency or network blips cannot fail or slow down client job submission.
5. **Response:** An HTTP 201 Created response is returned with the RFC 7807 compliant `JobResponse` DTO.

### B. Asynchronous Event Streaming Path (Outbox → Publisher → Kafka)
1. **Scheduled Polling Loop:** The `OutboxPublisher` wakes up every configured interval (default `1000ms`).
2. **Safe Batch Acquisition:** Runs `SELECT ... FROM outbox_events WHERE status = 'PENDING' ORDER BY created_at ASC LIMIT :batchSize FOR UPDATE SKIP LOCKED`.
   - Any concurrent publisher instances skip locked rows, enabling horizontal scaling without lock collisions.
3. **Kafka Publishing:**
   - Topic: `orchestrix.jobs`
   - Key: `jobId` (guarantees per-job partition affinity and FIFO ordering).
   - Headers: `X-Correlation-Id`, `X-Event-Type`, `X-Aggregate-Id`.
   - Payload: Versioned `JobSubmittedEvent` JSON schema.
4. **Broker Acknowledgment:** The publisher waits for broker confirmation (`acks=all`, idempotent producer).
5. **State Update:** Upon Kafka ACK, the row status in `outbox_events` transitions to `PUBLISHED` with `published_at = NOW()`.
6. **Failure Recovery:** If the Kafka broker is unreachable, the event remains `PENDING` with an incremented `attempts` counter and is automatically retried on subsequent cycles.

---

## 4. Key Architectural Boundaries & Guarantees

| Boundary | Technology / Pattern | Semantics / Guarantee |
| :--- | :--- | :--- |
| **Ingestion Atomicity** | PostgreSQL Single-Database Transaction | Atomic all-or-nothing persistence of `jobs` and `outbox_events`. |
| **State Transitions** | Finite State Machine (`JobStateMachine`) | Enforces legal transitions; rejects invalid jumps with HTTP 409 Conflict. |
| **Concurrency Control** | Optimistic Locking (`@Version` on `jobs`) | Prevents lost updates under concurrent modifications. |
| **Publisher Concurrency** | PostgreSQL `FOR UPDATE SKIP LOCKED` | Disjoint batch claiming across multiple publisher nodes without blocking. |
| **Message Delivery** | Transactional Outbox + Idempotent Producer | **At-Least-Once Delivery** (duplicate publication accepted during crash recovery). |
| **Partition Ordering** | Kafka Partition Key = `jobId` | Strict FIFO per-job ordering across distributed worker pools. |

---

## 5. Architectural Status & Roadmap

- **IMPLEMENTED (Phase 0, 1, 2, 3):**
  - REST API for job submission, query, pagination, filtering, state transitions, and cancellation.
  - Domain state machine with optimistic concurrency control.
  - Flyway migrations for `jobs` and `outbox_events`.
  - Transactional Outbox Pattern with PostgreSQL `FOR UPDATE SKIP LOCKED`.
  - OutboxPublisher publishing to Kafka topic `orchestrix.jobs`.
  - Correlation ID propagation across HTTP, MDC, and Kafka headers.
  - Testcontainers test suite for PostgreSQL and Kafka.

- **DESIGNED:**
  - Topic topology: `orchestrix.jobs` (6 partitions baseline) and `orchestrix.jobs.dlq`.
  - At-least-once delivery with consumer-side idempotency.
  - Selection of Kafka over RabbitMQ and PostgreSQL queues (ADR 0004).

- **PLANNED (Future Phases):**
  - **Phase 4:** Distributed worker daemons consuming `orchestrix.jobs`.
  - **Phase 5:** Redis distributed locking and idempotency deduplication.
  - **Phase 6:** Retry infrastructure and Dead-Letter Queue (DLQ) processing.
  - **Phase 7:** Cron and delayed job scheduling.
  - **Phase 8:** Directed Acyclic Graph (DAG) workflow dependencies.
