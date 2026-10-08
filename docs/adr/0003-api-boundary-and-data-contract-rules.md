# ADR 0003: API Boundary and Data Contract Rules

- **Status:** Accepted
- **Date:** 2026-10-08
- **Deciders:** Lead Backend Engineer

## Context
Exposing persistence models (JPA entities) directly through HTTP controller signatures causes tight coupling between internal database schema and external client contracts, leaks internal fields, and invites inadvertent mass-assignment security vulnerabilities. Furthermore, inconsistent error formats frustrate client integration and complicate automated recovery.

## Decision
1. **Strict DTO Isolation:**
   - All inbound payloads and outbound responses are modeled as Java `record` types in DTO packages.
   - Persistence entities must never cross the service/controller boundary into API contracts.
2. **Standardized Problem Representation:**
   - All error responses conform to a unified `ErrorResponse` structure carrying an application-specific `ErrorCode` (e.g. `ORCH-4040`), timestamp, path, and validation field details.
3. **Fail-Fast Validation:**
   - Validation occurs before any domain processing via Jakarta Bean Validation annotations, captured centrally by `GlobalExceptionHandler`.

## Tradeoffs Considered
1. **Direct Entity Exposure:**
   - *Pros:* Slightly fewer classes to write initially.
   - *Cons:* Fragile, causes serialization cycles, leaks database internal structures, and creates security risks. Strictly unacceptable for production systems.
2. **Generic Untyped Maps (`Map<String, Object>`):**
   - *Pros:* Extreme flexibility.
   - *Cons:* Complete loss of compile-time type safety, missing OpenAPI schema generation, and high risk of runtime parsing errors.

## Consequences
- Requires explicit mapping between DTOs and entities.
- Ensures stable API contracts, backward compatibility, and clean API documentation.
