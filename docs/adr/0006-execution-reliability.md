# ADR 0006: Execution Reliability: Locking, Idempotency and Retries

## Status
Accepted

## Context
Kafka delivery is at-least-once, workers can die mid-job, and clients repeat requests after timeouts.

## Decision
1. **PostgreSQL decides job ownership.** A worker starts an attempt through an optimistic-locked state
   transition, and its result is accepted only for that worker id and attempt number.
2. **A Redis (Redisson) lock per job** keeps a second worker from starting while the first is alive.
   Its watchdog releases it shortly after a process dies.
3. **Submission idempotency lives in PostgreSQL**, as a unique index on `(tenant_id, idempotency_key)`,
   not in Redis as first sketched. The index commits atomically with the job, needs no expiry and keeps
   the API independent of Redis.
4. **Retries are database state** (`RETRYING` with `next_retry_at`), not Kafka retry topics or sleeping
   consumers, so they survive restarts and do not block partitions.
5. **Heartbeats** detect abandoned jobs. They update the row without changing its version.

## Consequences
- Execution stays at-least-once; handlers must tolerate repeats.
- A crashed job waits for `stale-timeout` (60 s by default) before it is recovered.
- Attempts longer than `execution-timeout` (4 min by default) need that setting and Kafka's
  `max.poll.interval.ms` raised together.
