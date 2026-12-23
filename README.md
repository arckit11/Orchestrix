# Orchestrix

> **Distributed Job and Workflow Orchestration Platform**

Orchestrix is a resilient, horizontally scalable distributed job and workflow orchestration engine built with Java 21, Spring Boot 3, Apache Kafka, PostgreSQL, and Redis. It provides asynchronous job processing, strict state machine transitions, idempotency guarantees, distributed locking, dead-letter recovery, and production-grade observability.

---

## Highlights

- **Decoupled Architecture:** Independently scalable REST API ingestion gateway (`orchestrix-api`) and background execution worker fleet (`orchestrix-worker`).
- **Resilience by Design:** At-least-once task delivery, distributed lease coordination, exponential backoff with jitter, and dead-letter queues.
- **Modern Concurrency:** Java 21 Virtual Threads for lightweight, high-throughput concurrent I/O.
- **Web Dashboard:** Submit, follow and retry jobs, build workflow graphs and manage cron schedules in the browser.
- **Enterprise Observability:** Micrometer metrics exported to Prometheus and visualized with Grafana dashboards.
- **Clean Architecture & Strict Type Boundaries:** Entities are shielded behind immutable DTO records and strongly-typed domain boundaries.

---

## Technology Stack

- **Language:** Java 21 (LTS)
- **Framework:** Spring Boot 3.3.4
- **Build System:** Apache Maven 3.9+
- **Persistence:** PostgreSQL 16 / Spring Data JPA / HikariCP
- **Message Broker:** Apache Kafka 7.6 (KRaft mode)
- **Distributed Locking:** Redis 7 / Redisson
- **Security:** Spring Security 6
- **Observability:** Micrometer, Prometheus, Grafana
- **Testing:** JUnit 5, AssertJ, Mockito, Testcontainers

---

## Repository Structure

```
orchestrix/
├── orchestrix-common/     # Error model and shared utilities
├── orchestrix-core/       # Domain model, state machine, repositories, Flyway migrations
├── orchestrix-api/        # REST API and outbox publisher (port 8080)
├── orchestrix-worker/     # Job execution and scheduling (port 8081)
├── infra/                 # Prometheus and Grafana configuration
├── docs/                  # Architecture, state machine, outbox, ADRs
├── docker-compose.yml     # PostgreSQL, Kafka, Redis, Prometheus, Grafana, optionally the apps
└── Dockerfile             # Builds either application
```

---

## Getting Started

Needs JDK 21 and Docker with Compose.

### 1. Configure
```bash
cp .env.example .env      # then change the API keys
```

### 2. Run everything in containers
```bash
docker compose --profile apps up -d --build
```

### Or run the applications from source
```bash
docker compose up -d                       # infrastructure only
./mvnw install -DskipTests                 # once, so that each module can be run on its own
./mvnw spring-boot:run -pl orchestrix-api
./mvnw spring-boot:run -pl orchestrix-worker   # in a second terminal
```

- Dashboard: `http://localhost:8080`
- API: `http://localhost:8080/api/v1`, Swagger UI at `/swagger-ui.html`
- Worker health: `http://localhost:8081/actuator/health`
- Grafana: `http://localhost:3000` (admin / admin), Prometheus: `http://localhost:9090`

If port 5432 is already taken, set `POSTGRES_PORT` and `DB_PORT` to the same free port in `.env`.

### Test
```bash
./mvnw clean verify       # needs Docker for Testcontainers
```

---

## Dashboard

Open `http://localhost:8080` and sign in with an API key from `.env`: the admin key shows every
tenant, a tenant key shows only that tenant. The key is kept in the browser tab's session storage and
is forgotten when the tab closes.

| Page | What you can do |
|---|---|
| Overview | Job counts by status, jobs created per hour, recent jobs |
| Jobs | Filter, submit, inspect payload, result and error, cancel, retry, run again |
| Workflows | Build a multi-step workflow and watch its dependency graph |
| Schedules | Create, pause, resume and delete cron schedules |

The pages are plain HTML, CSS and JavaScript in `orchestrix-api/src/main/resources/static`, served by
the API. There is no separate frontend build.

---

## Using the API

Send an API key in `X-API-Key`. The examples use the keys from `.env.example`.

```bash
KEY='X-API-Key: local-acme-key'
JSON='Content-Type: application/json'

# A job. The optional Idempotency-Key makes a repeated request return the same job.
curl -X POST localhost:8080/api/v1/jobs -H "$KEY" -H "$JSON" -H 'Idempotency-Key: order-42' \
  -d '{"tenantId":"tenant-acme","type":"echo","payload":{"hello":"world"}}'

# A workflow: "second" starts after "first" completes
curl -X POST localhost:8080/api/v1/workflows -H "$KEY" -H "$JSON" \
  -d '{"tenantId":"tenant-acme","name":"demo","steps":[
        {"name":"first","type":"sleep","payload":{"millis":1000}},
        {"name":"second","type":"echo","payload":{},"dependsOn":["first"]}]}'

# A schedule, every day at 02:00 (fields: second minute hour day month weekday)
curl -X POST localhost:8080/api/v1/schedules -H "$KEY" -H "$JSON" \
  -d '{"tenantId":"tenant-acme","name":"nightly","type":"echo","payload":{},"cron":"0 0 2 * * *"}'
```

| Endpoint | Purpose |
|---|---|
| `POST /api/v1/jobs` | Submit; optional `priority`, `scheduledAt`, `maxAttempts` |
| `GET /api/v1/jobs`, `GET /api/v1/jobs/{id}` | List and inspect, including result and last error |
| `POST /api/v1/jobs/{id}/cancel` | Cancel |
| `POST /api/v1/jobs/{id}/transition` | Manual state change (admin key) |
| `POST /api/v1/workflows`, `GET`, `GET /{id}`, `POST /{id}/cancel` | Workflows |
| `POST /api/v1/schedules`, `GET`, `DELETE /{id}`, `POST /{id}/pause` and `/resume` | Cron schedules |
| `GET /api/v1/stats`, `GET /api/v1/me` | Job counts; who the key belongs to |

## Adding a job type

Built in: `echo` and `sleep`. For your own, add a Spring bean in `orchestrix-worker` that implements
`JobHandler`. Handlers may run more than once, so make side effects idempotent.

```java
@Component
public class EmailHandler implements JobHandler {
    public String type() { return "email.send"; }

    public Object execute(JobContext context) throws Exception {
        // context.payload(), context.jobId(), context.attempt()
        return Map.of("sent", true);
    }
}
```

---

## Documentation

- [Architecture](docs/architecture.md)
- [Job state machine](docs/job-state-machine.md)
- [Transactional outbox](docs/outbox-pattern.md)
- [Coding conventions](docs/coding-conventions.md)
- [Architecture decision records](docs/adr/README.md)
