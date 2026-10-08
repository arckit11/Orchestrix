# ADR 0002: Technology Stack and Runtime Baseline

- **Status:** Accepted
- **Date:** 2026-10-08
- **Deciders:** Lead Backend Engineer

## Context
Orchestrix is engineered to handle distributed asynchronous task orchestration at scale, with high durability, horizontal elasticity, state consistency, and production observability. The technology stack must balance performance, maintainability, type safety, and real-world enterprise adoption.

## Decision
We select the following baseline stack:
- **Language & Runtime:** Java 21 LTS with Virtual Threads (`spring.threads.virtual.enabled=true`).
- **Framework:** Spring Boot 3.3.x for modern configuration, native observability integration, and production-tested ecosystem.
- **Relational Persistence:** PostgreSQL 16 via Spring Data JPA and HikariCP for ACID-compliant state persistence, optimistic locking, and complex state queries.
- **Message Broker:** Apache Kafka (KRaft mode) for partitioned, ordered, persistent event and task distribution across worker groups.
- **Distributed Cache & Locking:** Redis 7 with Redisson for distributed locks, lease renewals, and fast idempotency cache lookups.
- **Observability:** Micrometer + Prometheus + Grafana for metrics instrumentation (SLAs, queue lag, execution durations, retry rates).
- **Testing:** JUnit 5, AssertJ, and Testcontainers for integration testing with authentic infrastructure.

## Tradeoffs Considered
1. **Virtual Threads vs Reactive (Project Reactor):**
   - *Choice:* Virtual Threads.
   - *Rationale:* Virtual threads in Java 21 allow straightforward imperative, debuggable code while providing high concurrency for blocking I/O calls without the mental complexity, stack trace obfuscation, and context propagation hazards of reactive streams.
2. **Kafka vs RabbitMQ:**
   - *Choice:* Apache Kafka.
   - *Rationale:* Kafka provides immutable partitioned log semantics, replayability, consumer group scaling, and high-throughput durability under heavy backpressure.
3. **Redis Redisson vs Database-level locks (`SELECT ... FOR UPDATE`):**
   - *Choice:* Redis Redisson distributed locks.
   - *Rationale:* Long-running tasks holding DB row locks exhaust database connection pools. Redis Redisson provides distributed reentrant locks with watchdog automatic lease renewals without starving the primary DB pool.

## Consequences
- Requires developers to have Docker available for local Testcontainers execution.
- Delivers predictable latency, production-grade observability, and horizontal scalability.
