# ADR 0001: Modular Monorepo Structure

- **Status:** Accepted
- **Date:** 2026-10-08
- **Deciders:** Lead Backend Engineer

## Context
Orchestrix is a distributed orchestration engine with two distinct runtime execution concerns:
1. An HTTP-facing REST API gateway responsible for job submission, query, authentication, and state reporting.
2. A scalable worker execution daemon consuming tasks from Kafka, handling worker concurrency, distributed locking via Redis, retries, and task execution.

We need a repository organization that enforces clean architectural boundaries, avoids cyclic dependencies, enables code reuse for domain invariants, and supports independent scalability and packaging.

## Decision
We organize the project as a **multi-module Maven monorepo**:
- `orchestrix-common`: Shared utilities, standard error hierarchy, standard RFC-7807 error responses, and value objects. No dependency on web frameworks.
- `orchestrix-core`: Core domain models (Job, Task, Workflow), state machine rules, persistence repositories, and event interfaces. Depends only on `orchestrix-common`.
- `orchestrix-api`: Spring Boot 3 web application exposing REST endpoints, OpenAPI docs, and Spring Security.
- `orchestrix-worker`: Spring Boot 3 daemon executing background tasks, Kafka consumers, and locking mechanics.

## Tradeoffs Considered
1. **Single Monolithic Application:**
   - *Pros:* Easiest to setup initially; single jar deployment.
   - *Cons:* Blurs runtime boundaries. In high-load scenarios, worker CPU consumption directly starves HTTP request serving threads. Violates the distributed separation of concerns.
2. **Multi-Repo (Separate Repositories per Service):**
   - *Pros:* Strict physical isolation.
   - *Cons:* Extreme overhead in early development phases, required publishing internal shared libraries to a Maven repository, version synchronization friction across API and Worker.
3. **Modular Monorepo (Chosen):**
   - *Pros:* Strong compile-time module boundaries; single build command (`./mvnw clean verify`); separate deployable artifacts (`orchestrix-api.jar` and `orchestrix-worker.jar`) that scale independently in Kubernetes/Docker.

## Consequences
- Clean compile-time separation ensures controllers cannot access worker internals, and workers do not carry web server overhead.
- Requires maintaining inter-module Maven dependencies and reactor lifecycle.
