# Orchestrix — Job State Machine & Concurrency Control

This document defines the formal lifecycle, state transition model, and concurrency control architecture for Orchestrix jobs.

---

## 1. Lifecycle State Diagram

The lifecycle of an Orchestrix job is governed by an explicit finite state machine. Transitions outside the defined directed paths are rejected at the domain boundary.

```mermaid
stateDiagram-v2
    [*] --> CREATED

    CREATED --> QUEUED
    CREATED --> CANCELLED

    QUEUED --> RUNNING
    QUEUED --> CANCELLED

    RUNNING --> COMPLETED
    RUNNING --> FAILED
    RUNNING --> RETRYING
    RUNNING --> CANCELLED

    RETRYING --> QUEUED
    RETRYING --> FAILED
    RETRYING --> DEAD_LETTER

    FAILED --> RETRYING

    COMPLETED --> [*]
    CANCELLED --> [*]
    DEAD_LETTER --> [*]
```

---

## 2. State Definitions

| State | Lifecycle Stage | Description | Terminal? | Cancellable? |
|---|---|---|---|---|
| `CREATED` | Initial | Job has been accepted via the REST API and persisted in PostgreSQL. It has not yet been enqueued for execution. | No | Yes |
| `QUEUED` | Ready | Job has been placed in the work queue and is awaiting an available worker thread/process. | No | Yes |
| `RUNNING` | Active | Job is actively being processed by a worker. Heartbeats and progress may be tracked. | No | Yes |
| `RETRYING` | Intermediate | Job execution failed with an eligible retry condition. Waiting before re-enqueuing or exhaustion. | No | No |
| `FAILED` | Permanent Failure | A non-retryable error. An admin can still move it to `RETRYING`. | No | No |
| `COMPLETED` | Final Success | Job finished successfully. No further processing is permitted. | **Yes** | No |
| `CANCELLED` | Final Abort | Job was explicitly aborted by a client or operator. No further processing is permitted. | **Yes** | No |
| `DEAD_LETTER`| Final Exhaustion | Job exhausted all retry attempts or suffered an unrecoverable poison-pill error. Requires manual intervention. | **Yes** | No |

---

## 3. Valid Transitions Matrix

Workers drive these transitions automatically. `POST /api/v1/jobs/{id}/transition` performs them by hand
and requires the admin API key.

Every state change must match an explicit directed edge in the transition graph:

| Source State | Target State | Trigger / Scenario |
|---|---|---|
| `CREATED` | `QUEUED` | Ingestion pipeline enqueues the job for scheduling. |
| `CREATED` | `CANCELLED` | Client or operator cancels before the job is queued. |
| `QUEUED` | `RUNNING` | Worker claims and begins executing the job. |
| `QUEUED` | `CANCELLED` | Client or operator cancels while job is waiting in queue. |
| `RUNNING` | `COMPLETED` | Worker completes execution successfully. |
| `RUNNING` | `FAILED` | Worker encounters a non-retryable error. |
| `RUNNING` | `RETRYING` | Worker encounters a transient failure and initiates retry backoff. |
| `RUNNING` | `CANCELLED` | Client or operator issues cancellation during active execution. |
| `RETRYING` | `QUEUED` | Backoff delay elapses; job re-enters queue for another attempt. |
| `RETRYING` | `FAILED` | Retry preparation or backoff fails. |
| `RETRYING` | `DEAD_LETTER` | Configured max retry count is exhausted; moved to dead-letter storage. |
| `FAILED` | `RETRYING` | Automatic or manual retry policy initiates a new attempt. |

---

## 4. Invalid Transitions and Rejection Model

Any transition not in the matrix above is strictly forbidden and produces an `InvalidStateTransitionException` (`HTTP 409 Conflict`), returning a structured error response with error code `ORCH-4091`.

### Representative Forbidden Transitions:

- `COMPLETED` → `RUNNING`: A completed job cannot be restarted or re-executed.
- `FAILED` → `COMPLETED`: A failed job cannot magically succeed without re-execution.
- `CANCELLED` → `QUEUED`: An aborted job cannot be put back into the queue.
- `DEAD_LETTER` → `QUEUED`: Dead-lettered jobs cannot bypass remediation protocols.
- `CREATED` → `COMPLETED`: A job cannot complete without ever being queued or run.
- `QUEUED` → `COMPLETED`: A job cannot complete without transitioning to `RUNNING`.
- `RETRYING` → `CANCELLED`: Once in retry backoff, state must be resolved to `QUEUED`, `FAILED`, or `DEAD_LETTER`.

### RFC 7807 Conflict Error Example:

```json
{
  "status": 409,
  "error": "Conflict",
  "message": "Cannot transition job 550e8400-e29b-41d4-a716-446655440000 from COMPLETED to RUNNING",
    "path": "/api/v1/jobs/550e8400-e29b-41d4-a716-446655440000/transition",
  "errorCode": "ORCH-4091",
  "timestamp": "2026-10-08T15:00:00Z"
}
```

---

## 5. Architectural Rationale: Why a Domain State Machine?

In a distributed job orchestrator, multiple decoupled components (API gateways, schedulers, dispatchers, workers, timeout monitors, and management dashboards) interact with the same underlying job records.

1. **Invariants Protection**: Enforcing transitions inside a centralized domain component (`JobStateMachine`) ensures that domain rules cannot be bypassed or duplicated across controllers, workers, or asynchronous event listeners.
2. **Defensive against Race Conditions**: A job marked `CANCELLED` by an operator cannot later be overwritten with `COMPLETED` by a slow worker that finished processing after the cancellation.
3. **Auditability and Traceability**: Every state transition is deliberate, logged with prior state, target state, and version, preventing erratic or untraceable state jumping.
4. **Clean Domain Separation**: Controllers only validate HTTP transport contracts; persistence layers only handle storage; the domain encapsulates lifecycle rules.

---

## 6. Architectural Rationale: Why Optimistic Locking?

Distributed systems require concurrency control to prevent **lost updates** when multiple actors read and update the same job concurrently.

### Why Optimistic Locking instead of Pessimistic Locking?
- **High Throughput / Low Contention**: In Orchestrix, concurrent modifications on the *same* job are exceptional rather than the norm (e.g. an operator cancelling a job while a worker completes it, or two workers competing to claim a queued job).
- **No Database Lock Stalls**: Pessimistic locks (`SELECT ... FOR UPDATE`) hold physical database row locks for the entire transaction duration. If a worker transaction takes seconds or encounters network latency, other queries block, consuming connection pool resources.
- **Deadlock Avoidance**: Optimistic locking does not acquire long-lived database locks, eliminating distributed deadlocks between concurrent multi-record operations.

### Implementation Details:
- The `jobs` table contains a `version BIGINT NOT NULL DEFAULT 0` column.
- The `Job` entity is mapped with JPA `@Version private Long version;`.
- At SQL level, Hibernate generates:
  ```sql
  UPDATE jobs
  SET status = ?, version = version + 1, updated_at = ?
  WHERE id = ? AND version = ?
  ```
- If another transaction has committed in the interim, zero rows match the `WHERE version = ?` predicate. Hibernate detects zero updated rows and throws `OptimisticLockException` (wrapped by Spring as `OptimisticLockingFailureException`).
- `GlobalExceptionHandler` translates this into `HTTP 409 Conflict` (`ORCH-4092`), shielding client applications from raw database or ORM exceptions.

---

## 7. Example Concurrent Update Scenario

Consider two concurrent processes (Thread A and Thread B) attempting to modify the same job simultaneously:

```
Timeline:

   Thread A (Worker 1)                      Thread B (Operator Cancel)
         |                                             |
  [T1]   |--- Read Job (status=QUEUED, ver=5) -------->|
         |                                             |--- Read Job (status=QUEUED, ver=5)
  [T2]   |                                             |
         |--- Begin state change: QUEUED -> RUNNING    |--- Begin state change: QUEUED -> CANCELLED
  [T3]   |                                             |
         |--- UPDATE jobs                              |
         |    SET status='RUNNING', version=6          |
         |    WHERE id='...' AND version=5             |
         |    (1 row updated - SUCCESS)                |
  [T4]   |                                             |--- UPDATE jobs
         |--- COMMIT (Database version is now 6)       |    SET status='CANCELLED', version=6
         |                                             |    WHERE id='...' AND version=5
         |                                             |    (0 rows updated - CONFLICT!)
  [T5]   |                                             |
         |                                             |--- OptimisticLockException thrown
         |                                             |--- Rollback transaction
         |                                             |--- Return HTTP 409 Conflict (ORCH-4092)
```

### Result:
- Thread A's transition succeeds cleanly; job is now `RUNNING` with `version = 6`.
- Thread B detects that the record was modified concurrently. Thread B fails safely without overwriting Thread A.
- The client receives an unambiguous `409 Conflict`, allowing them to re-read the updated job state and determine if cancellation is still appropriate.
