# Orchestrix Architecture

## 1. Components

```mermaid
flowchart LR
    Browser([Dashboard]) -->|API key| API
    Client([HTTP client]) -->|API key| API[orchestrix-api]
    API -->|job + outbox event, one transaction| PG[(PostgreSQL)]
    API -->|OutboxPublisher| K{{Kafka: orchestrix.jobs}}
    K --> W[orchestrix-worker]
    W -->|state, results, retries, schedules| PG
    W <-->|per-job lock| R[(Redis)]
    PG -->|exhausted retries, via outbox| DLQ{{Kafka: orchestrix.jobs.dlq}}
```

| Module | Contents |
|---|---|
| `orchestrix-common` | Error model and correlation-id context |
| `orchestrix-core` | Entities, state machine, repositories, Flyway migrations, `JobDispatcher` |
| `orchestrix-api` | REST API, web dashboard, API-key security, outbox publisher |
| `orchestrix-worker` | Kafka consumer, job handlers (including the document ones), retries, scheduler |

PostgreSQL is the source of truth. Kafka messages only say "job X is ready"; the worker reads the job
from the database before acting.

## 2. A job's life

1. **Submit.** The API stores the job (`CREATED`) and a `PENDING` outbox event in one transaction.
2. **Publish.** `OutboxPublisher` sends the event to Kafka and marks the job `QUEUED`.
3. **Claim.** A worker takes a Redis lock on the job, moves it to `RUNNING` and counts the attempt.
4. **Execute.** The handler runs with a heartbeat and a timeout.
5. **Record.** `COMPLETED` with a result, or one of the failure paths below. The Kafka offset is
   committed only after this.

| Failure | Result |
|---|---|
| Handler throws | `RETRYING`, then re-queued after exponential backoff with jitter |
| Attempts exhausted | `DEAD_LETTER`, and an event on `orchestrix.jobs.dlq` |
| `NonRetryableJobException` or unknown job type | `FAILED` (an admin can move it to `RETRYING`) |
| Worker dies | Heartbeat goes stale; another worker recovers the job |
| Unreadable Kafka message | Moved to `orchestrix.jobs.dlq` |
| PostgreSQL or Redis unavailable | The consumer retries the message until it succeeds |

The states and allowed transitions are in [job-state-machine.md](job-state-machine.md).

## 3. Scheduling and workflows

Every worker runs `JobScheduler` once a second. It uses `FOR UPDATE SKIP LOCKED`, so each row is
handled by one worker.

- **Delayed jobs** (`scheduledAt`) are dispatched when due.
- **Cron schedules** create a job at each firing. Firings missed while no worker ran are not replayed.
- **Workflows** are jobs joined by dependency edges. A step is dispatched once all its dependencies are
  `COMPLETED`. If any step ends `FAILED`, `DEAD_LETTER` or `CANCELLED`, the workflow fails and the
  steps not yet started are cancelled.
- **Retries** and **abandoned jobs** are re-queued here too.

### Documents

An upload is stored in PostgreSQL and becomes a workflow: one `document.page` job per page and one
`document.report` job that depends on all of them. A page job extracts the text, falls back to
Tesseract for scans and stores a preview. The report job receives the page jobs' results as its
inputs (`JobContext.inputs()`, available to any workflow step) and computes keywords and a summary.

Files live in the database so that any worker can reach them without a shared disk. That suits the
10 MB limit; much larger files would belong in object storage.

### When a worker dies

![Recovered document](images/report.png)

| After | What happens (with the Compose settings) |
|---|---|
| about 5 s | The dashboard shows the worker as not responding |
| about 10 s | Its running jobs have no heartbeat and are marked for retry; the Redis locks expire |
| about 10 s | Kafka gives its partitions to the remaining workers |
| then | The jobs are dispatched again and recorded as a new attempt |

Each attempt is kept in `job_attempts`, which is where the dashboard's timeline comes from. Workers
report themselves in the `workers` table once a second.

## 4. Guarantees and limits

- **At-least-once execution.** A handler can run again after a crash, so side effects must be
  idempotent. The job id is a convenient key.
- **One current attempt.** The Redis lock, optimistic locking and the attempt number stop a late or
  duplicate worker from overwriting a newer result.
- **Idempotent submission.** An `Idempotency-Key` header is unique per tenant in PostgreSQL.
- **Cooperative cancellation.** Cancelling a running job interrupts its thread. A handler that ignores
  interrupts keeps running, but its result is discarded.
- **A long job holds its Kafka partition.** A consumer runs one job at a time, so later jobs on the
  same partition wait for it. Other partitions carry on, also while workers join or leave, because the
  group uses cooperative rebalancing. Add partitions and workers if long jobs are common.
- **Priority** is stored and reported but does not reorder execution.
- **The API publishes all events**, so retries and schedules need at least one API instance running.

## 5. Security

API keys come in `X-API-Key` or `Authorization: Bearer`. A tenant key is limited to that tenant's jobs,
workflows and schedules. The admin key covers all tenants, manual state transitions and metrics.
Health, API documentation and the
dashboard's static files are public; the data the dashboard shows needs a key, and its pages are served
with a Content-Security-Policy that allows only their own scripts. The worker's actuator port has no authentication and must not
be exposed publicly. TLS is expected to be terminated in front of the applications.

## 6. Observability

| Metric | Meaning |
|---|---|
| `orchestrix.jobs.submitted` | Jobs submitted individually through the API |
| `orchestrix.jobs.completed` | Successful attempts |
| `orchestrix.jobs.failed` | Failed attempts, tagged `retryable` |
| `orchestrix.jobs.dead_lettered` | Jobs that exhausted their attempts |
| `orchestrix.jobs.execution.time` | Attempt duration, tagged `type` and `outcome` |
| `orchestrix.worker.active` | Attempts running now |
| `orchestrix.outbox.pending` | Events waiting for Kafka |

Grafana loads the dashboard in `infra/grafana/dashboards`. Log lines include the request's correlation
id. Readiness checks PostgreSQL, and on the worker also Redis. Kafka is deliberately left out so that
an outage does not stop the API from accepting jobs.
