# Orchestrix

> **Distributed Job and Workflow Orchestration Platform**

Orchestrix is a resilient, horizontally scalable distributed job and workflow orchestration engine built with Java 21, Spring Boot 3, Apache Kafka, PostgreSQL, and Redis. It provides asynchronous job processing, strict state machine transitions, idempotency guarantees, distributed locking, dead-letter recovery, and production-grade observability.

---

## Highlights

- **Decoupled Architecture:** Independently scalable REST API ingestion gateway (`orchestrix-api`) and background execution worker fleet (`orchestrix-worker`).
- **Resilience by Design:** At-least-once task delivery, distributed lease coordination, exponential backoff with jitter, and dead-letter queues.
- **Modern Concurrency:** Java 21 Virtual Threads for lightweight, high-throughput concurrent I/O.
- **Enterprise Observability:** Micrometer metrics exported to Prometheus and visualized with Grafana dashboards.
- **Clean Architecture & Strict Type Boundaries:** Entities are shielded behind immutable DTO records and strongly-typed domain boundaries.

---

## Technology Stack

- **Language:** Java 21 (LTS)
- **Framework:** Spring Boot 3.3.4
- **Build System:** Apache Maven 3.9+
- **Persistence:** PostgreSQL 16 / Spring Data JPA / HikariCP
- **Message Broker:** Apache Kafka 7.6 (KRaft mode)
- **Cache & Distributed Locking:** Redis 7 / Redisson
- **Security:** Spring Security 6
- **Observability:** Micrometer, Prometheus, Grafana
- **Testing:** JUnit 5, AssertJ, Mockito, Testcontainers

---

## Repository Structure

```
orchestrix/
├── pom.xml                               # Root reactor Maven build file
├── mvnw                                  # Maven wrapper script
├── .gitignore                            # Clean Git exclusion rules
├── .env.example                          # Environment variable configuration template
├── docker-compose.yml                    # Local infrastructure (PostgreSQL, Kafka, Redis, Prometheus, Grafana)
├── ARCHITECTURE.md                       # Comprehensive architecture and distributed systems blueprint
├── README.md                             # Project overview and run guide
├── docs/
│   ├── coding-conventions.md             # Code quality, package design, error handling, and testing standards
│   └── adr/                              # Architecture Decision Records
│       ├── README.md                     # ADR index and guidelines
│       ├── 0001-modular-monorepo-structure.md
│       ├── 0002-technology-stack-and-runtime-baseline.md
│       └── 0003-api-boundary-and-data-contract-rules.md
├── infra/
│   └── prometheus/
│       └── prometheus.yml                # Prometheus scrape targets for API & Worker
├── orchestrix-common/                    # Shared DTO records, error codes, and exception models
├── orchestrix-core/                      # Domain aggregate roots, state machine, repository interfaces
├── orchestrix-api/                       # Spring Boot REST API application (port 8080)
└── orchestrix-worker/                    # Spring Boot distributed worker daemon (port 8081)
```

---

## Prerequisites

- **Java Development Kit (JDK):** Version 21 or later
- **Maven:** Version 3.9+ (or use the included `./mvnw`)
- **Docker & Docker Compose:** For running local infrastructure dependencies

---

## Getting Started

### 1. Clone & Configure Environment
```bash
git clone <repo-url> orchestrix
cd orchestrix
cp .env.example .env
```

### 2. Start Local Infrastructure
Start PostgreSQL, Apache Kafka, Redis, Prometheus, and Grafana using Docker Compose:
```bash
docker compose up -d
```

Verify running containers:
```bash
docker compose ps
```

### 3. Build the Project
Run a full clean build and execute all module tests:
```bash
./mvnw clean verify
```

### 4. Run the Applications

#### Run the REST API Gateway:
```bash
./mvnw spring-boot:run -pl orchestrix-api
```
- API Base URL: `http://localhost:8080`
- Actuator Health: `http://localhost:8080/actuator/health`
- Prometheus Metrics: `http://localhost:8080/actuator/prometheus`
- Swagger OpenAPI UI: `http://localhost:8080/swagger-ui.html`

#### Run the Worker Daemon:
```bash
./mvnw spring-boot:run -pl orchestrix-worker
```
- Worker Management Base: `http://localhost:8081`
- Worker Actuator Health: `http://localhost:8081/actuator/health`

---

## Documentation Links

- [Architecture Overview & Blueprint](docs/architecture.md)
- [Transactional Outbox Pattern](docs/outbox-pattern.md)
- [Job State Machine Specification](docs/job-state-machine.md)
- [Coding Conventions & Standards](docs/coding-conventions.md)
- [Architecture Decision Records (ADRs)](docs/adr/README.md)
  - [ADR 0001: Modular Monorepo Structure](docs/adr/0001-modular-monorepo-structure.md)
  - [ADR 0002: Technology Stack & Runtime Baseline](docs/adr/0002-technology-stack-and-runtime-baseline.md)
  - [ADR 0003: API Boundary & Data Contract Rules](docs/adr/0003-api-boundary-and-data-contract-rules.md)
  - [ADR 0004: Event Streaming Infrastructure: Kafka vs. RabbitMQ vs. PostgreSQL Queues](docs/adr/0004-kafka-over-rabbitmq.md)
  - [ADR 0005: Kafka Topic Partitioning Strategy and Message Key Design](docs/adr/0005-kafka-partitioning.md)

---

## Current Status & Roadmap

- [x] **Phase 0:** Repository initialization, multi-module architecture, environment verification, coding standards, ADRs, and container definitions.
- [x] **Phase 1:** Job Domain Entity, REST API (`/api/v1/jobs`), PostgreSQL persistence, Flyway migrations, RFC 7807 Problem Details, pagination/filtering, and Testcontainers test suite.
- [x] **Phase 2:** Job finite state machine (`JobStateMachine`), lifecycle transitions, optimistic concurrency control via PostgreSQL `@Version`, and concurrent race condition test suite.
- [x] **Phase 3:** Event-driven architecture with Apache Kafka (`orchestrix.jobs`), Flyway `outbox_events` migration, Transactional Outbox Pattern ensuring atomic ingestion, concurrent `OutboxPublisher` with PostgreSQL `FOR UPDATE SKIP LOCKED`, and at-least-once delivery guarantees.
- [ ] **Phase 4 (Planned):** Distributed worker daemon fleet (`orchestrix-worker`) consuming from Kafka, task executors, and job execution pipeline.
- [ ] **Phase 5 (Planned):** Distributed locking and idempotency layer via Redis / Redisson.
- [ ] **Phase 6 (Planned):** Exponential backoff retry policies, DLQ processing, and poison pill isolation.
- [ ] **Phase 7 (Planned):** Delayed and cron scheduling.
- [ ] **Phase 8 (Planned):** Workflow DAG engine and step dependency coordination.
