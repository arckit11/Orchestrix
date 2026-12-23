# Architecture Decision Records (ADRs)

This directory contains records of significant architectural decisions made throughout the development of Orchestrix.

## What is an ADR?
An Architecture Decision Record (ADR) captures a single architecture decision along with its context, options considered, consequences, and tradeoffs.

## Format
Every record follows the standard format:
1. **Title:** Short numbered title (e.g. `0001-modular-monorepo-structure.md`)
2. **Status:** Proposed | Accepted | Deprecated | Superseded
3. **Context:** The problem, requirements, and constraints motivating the decision
4. **Decision:** The chosen path and rationale
5. **Tradeoffs Considered:** Alternative designs and why they were rejected
6. **Consequences:** Positive and negative repercussions of this decision

## Index of Decisions
- [ADR 0001: Modular Monorepo Structure](0001-modular-monorepo-structure.md)
- [ADR 0002: Technology Stack and Runtime Baseline](0002-technology-stack-and-runtime-baseline.md)
- [ADR 0003: API Boundary and Data Contract Rules](0003-api-boundary-and-data-contract-rules.md)
- [ADR 0004: Event Streaming Infrastructure: Kafka vs. RabbitMQ vs. PostgreSQL Queues](0004-kafka-over-rabbitmq.md) (also linked as `001-kafka-over-rabbitmq.md`)
- [ADR 0005: Kafka Topic Partitioning Strategy and Message Key Design](0005-kafka-partitioning.md) (also linked as `003-kafka-partitioning.md`)
- [ADR 0006: Execution Reliability: Locking, Idempotency and Retries](0006-execution-reliability.md)
