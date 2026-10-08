# Orchestrix Engineering & Coding Conventions

These standards govern all development in Orchestrix to ensure production-grade robustness, maintainability, and clean distributed systems architecture suitable for enterprise systems and technical evaluation.

---

## 1. Package & Module Structure

Orchestrix follows a modular monorepo structure. All code resides within the `io.orchestrix` namespace.

```
io.orchestrix
├── common          # Shared utilities, custom error types, API error responses, and value objects
│   ├── error
│   ├── util
│   └── value
├── core            # Core domain entities, aggregate roots, repositories, domain events, business invariants
│   ├── domain
│   ├── event
│   ├── repository
│   └── service
├── api             # HTTP entry point (REST APIs, security, request validation, swagger, web controllers)
│   ├── config
│   ├── controller
│   ├── dto
│   ├── exception
│   └── service
└── worker          # Worker daemon (Kafka listeners, task executors, distributed locks, retry policies)
    ├── config
    ├── consumer
    ├── engine
    └── lock
```

### Dependency Flow Rules
- `orchestrix-common`: Zero dependency on sibling modules or framework web stacks.
- `orchestrix-core`: Depends only on `orchestrix-common` and basic persistence/validation abstractions. Must NOT depend on `orchestrix-api` or `orchestrix-worker`.
- `orchestrix-api`: Depends on `orchestrix-core` and `orchestrix-common`. Responsible for HTTP endpoints.
- `orchestrix-worker`: Depends on `orchestrix-core` and `orchestrix-common`. Responsible for background execution.

---

## 2. API Boundaries & Data Transfer Objects (DTOs)

1. **Entity Encapsulation:** JPA `@Entity` classes and database persistence models **must never be exposed** directly in REST controller signatures or API responses.
2. **DTO Immutability:** All incoming request payloads and outgoing API responses must be modeled as Java 21 `record`s.
3. **Explicit Mappers:** Mapping between DTOs and domain models must be explicit (dedicated mapper classes or factory methods), preventing unintended exposure of internal schema columns.
4. **Validation at Ingestion:** All request records must use `jakarta.validation.constraints` (`@NotNull`, `@NotBlank`, `@Size`, `@Pattern`, `@Positive`) to validate input before processing.

---

## 3. Database Constraints & Entity Design

1. **Defense-in-Depth Validation:** Data constraints must be enforced both at the application level (Bean Validation) and at the database schema level (`nullable = false`, `unique = true`, foreign keys, check constraints).
2. **Optimistic Locking:** Aggregate roots subject to concurrent modifications must maintain a `@Version` field to prevent lost updates without blocking reads.
3. **Audit Fields:** Core entities must track temporal history using immutable `Instant` timestamps (`createdAt`, `updatedAt`).

---

## 4. Error Handling & Failure Semantics

1. **Explicit Failure Handling:** Never silently swallow exceptions (`catch (Exception e) {}` is strictly forbidden). If an exception is caught, it must either be handled, enriched, or propagated with context.
2. **Standardized Error Hierarchy:**
   - Base domain exception: `OrchestrixException` (carries machine-readable `ErrorCode`).
   - Domain-specific subtypes: `ResourceNotFoundException`, `ConflictException`, `ValidationException`.
3. **Structured API Error Responses:** All HTTP error responses must adhere to `ErrorResponse` (RFC 7807 compatible), including:
   - Unique machine-readable error code (e.g., `ORCH-4040`)
   - Human-readable message
   - HTTP status code
   - Path and timestamp
   - Field-level validation error details when applicable

---

## 5. Logging & Observability

1. **SLF4J Only:** Use `org.slf4j.Logger` via `LoggerFactory.getLogger(...)`. `System.out` and `e.printStackTrace()` are forbidden.
2. **Structured Logging:** Log messages must provide contextual parameters (e.g., `jobId`, `workerId`, `attempt`).
3. **Log Levels:**
   - `ERROR`: Unhandled operational failures, external broker down, database connection drop.
   - `WARN`: Recoverable anomalies, transient retries, client-side validation rejections.
   - `INFO`: Lifecycle milestones (server startup, worker registration, batch completed).
   - `DEBUG`: Fine-grained execution tracing (heartbeat ticks, payload serialization).
4. **Distributed Tracing & Correlation:** Incoming requests must capture or generate a correlation/trace ID (`X-Correlation-Id`), propagated to MDC and Kafka headers.

---

## 6. Configuration & Secrets

1. **Externalized Configuration:** All operational parameters (hosts, ports, timeouts, pool sizes) must be configurable via `application.yml` and environment variables.
2. **No Hardcoded Secrets:** Credentials, API tokens, and connection passwords must use placeholder resolution (`${VAR_NAME:default_for_local_only}`) and never be checked into version control.
3. **Fail-Fast Configuration:** Validate critical configuration properties during startup using Spring Boot `@ConfigurationProperties` and `@Validated`.

---

## 7. Testing Standards

1. **Test Pyramid:**
   - **Unit Tests:** Fast, isolated tests for domain rules, state machine transitions, and DTO validations.
   - **Slice Tests:** `@WebMvcTest` or `@DataJpaTest` for controller contracts and repository queries.
   - **Integration Tests:** End-to-end flows with real dependencies using **Testcontainers** (PostgreSQL, Kafka, Redis).
2. **Determinism:** Tests must never depend on execution order or arbitrary `Thread.sleep()`. Use `Awaitility` for asynchronous assertions.
3. **Meaningful Assertions:** Prefer AssertJ (`assertThat(...)`) with fluent assertions. Avoid empty test methods.
