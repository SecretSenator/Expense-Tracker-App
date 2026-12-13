# Expense Tracker & Budget Alert REST API

A production-grade, multi-user **Expense Tracker & Monthly Budget Alert REST API** built with **Java 17** and **Spring Boot 3**, engineered to demonstrate **SDE-2 / 5 YOE** backend depth: financial precision, optimistic locking, idempotent writes, SQL query tuning, Redis caching & distributed rate limiting, `CompletableFuture` async bulk ingestion, Transactional Outbox + Apache Kafka alerting, AWS S3 receipt storage (LocalStack), Testcontainers integration tests, and 80%+ JaCoCo coverage.

> **Roadmap & Learning Spec:** See [PROJECT_PLAN.md](PROJECT_PLAN.md) for the full 10-day execution plan, SDE-2 gap analysis, and post-completion Capstone blueprint.

---

## What This Project Will Do (Target Architecture & Capabilities)

1. **Core Expense, Category & Budget Management**
   - Multi-user REST API (`/api/v1/...`) with `BigDecimal` (`DECIMAL(19,4)`, `HALF_UP`) financial precision, multi-currency support, JPA auditing, and soft deletes.
   - **Concurrency & Idempotency:** `@Version` optimistic locking on `MonthlyBudget` to prevent lost updates under concurrent writes + `Idempotency-Key` enforcement on expense creation to make retries safe.
2. **Database Engineering & Query Performance (MySQL 8 + Flyway)**
   - Versioned SQL schema migrations via **Flyway** (`ddl-auto=validate`).
   - Dynamic multi-filter queries via `JpaSpecificationExecutor`, N+1 elimination (`open-in-view=false`, `@EntityGraph`, DTO projections), composite indexes verified with `EXPLAIN ANALYZE`, and both offset and cursor/keyset pagination.
3. **Security Hardening (Spring Security 6 + JWT + Redis)**
   - Stateless JWT access tokens + rotating refresh tokens, immediate logout revocation via **Redis JTI blacklist**, RBAC (`ROLE_USER`, `ROLE_ADMIN`), and strict object-ownership checks (IDOR prevention).
   - **Redis Distributed Rate Limiting** protecting auth and write endpoints (`429 Too Many Requests` + `X-RateLimit-*` headers).
4. **Caching, Async Concurrency & Design Patterns**
   - Redis Cache-Aside for monthly summaries and category aggregations with JSON serialization, TTL + jitter, and deterministic cross-month cache eviction.
   - Bounded `ThreadPoolTaskExecutor` with MDC correlation propagation, `CompletableFuture` parallel dashboard aggregation, **Strategy + Factory** export engines (`CSV`, `JSON`), and async CSV bulk import jobs with per-row error reporting.
5. **Event-Driven Budget Alerts (Apache Kafka + Transactional Outbox)**
   - Atomic `OutboxEvent` persistence on 80% warning and 100% exceeded monthly budget thresholds, relayed to Kafka (`budget.alerts.v1`) and consumed idempotently with exponential backoff retries and a Dead Letter Topic (`budget.alerts.dlt`).
6. **Cloud Storage, Observability & CI/CD**
   - AWS SDK v2 (`S3Client` + `S3Presigner`) pre-signed URLs for receipt attachments and exported CSV reports via LocalStack.
   - Spring Boot Actuator probes/Prometheus metrics, correlation ID MDC logging, JUnit 5 + Mockito + Testcontainers (MySQL, Redis, Kafka), 80%+ JaCoCo gate, multi-stage non-root `Dockerfile`, and GitHub Actions CI.

---

## Execution Progress Log

### Day 1 — Foundation, Git Setup, Flyway & Domain Integrity *(Completed Implementation)*
- **Repository & Build Setup:**
  - Initialized Git repository on `main` and created [.gitignore](.gitignore) and [.env.example](.env.example).
  - Configured Spring Boot `3.4.5` / Java 17 (`--release 17`) Maven build in [pom.xml](pom.xml) with Web, Validation, Data JPA, Security, JWT (`jjwt`), Flyway (`flyway-core` + `flyway-mysql`), MySQL Connector/J, Data Redis, Spring Kafka, Actuator, SpringDoc OpenAPI, Testcontainers, and JaCoCo.
- **Local Infrastructure & Configuration:**
  - Added [docker-compose.yml](docker-compose.yml) for `mysql:8.4` and `redis:7.4-alpine` with healthchecks and persistent volumes.
  - Added [application.yml](src/main/resources/application.yml) (`open-in-view: false`, `ddl-auto: validate`, HikariCP tuning, Flyway enabled), [application-dev.yml](src/main/resources/application-dev.yml), and [logback-spring.xml](src/main/resources/logback-spring.xml) with `%X{correlationId}` tracing.
- **Flyway V1 Schema & Domain Entities:**
  - Created [V1__init_schema.sql](src/main/resources/db/migration/V1__init_schema.sql) defining `users`, `categories`, `expenses`, `monthly_budgets`, and `idempotency_records` with `DECIMAL(19,4)` money columns, `@Version` columns, MySQL 8 generated uniqueness scope columns, check constraints, and 10 seeded default categories.
  - Implemented JPA domain model (`BaseAuditableEntity`, `User`, `Category`, `Expense`, `MonthlyBudget` with 80%/100% threshold state transitions, `IdempotencyRecord`, `Role`, `PaymentMethod`).
- **Cross-Cutting Web & Financial Foundation:**
  - Built `MoneyUtils` (`BigDecimal` scale-4 `HALF_UP` normalization, currency validation, threshold percentage math).
  - Built `CorrelationIdFilter` (CRLF-safe `X-Correlation-Id` extraction/generation + MDC cleanup), `GlobalExceptionHandler` (RFC 7807 `ProblemDetail` payloads with `errorCode`, `timestamp`, `correlationId`, validation field errors, and `409 Conflict` on optimistic locking), `OpenApiConfig`, `JpaAuditingConfig`, `Day1SecurityConfig`, and `SystemHealthController` (`/api/v1/system/ping`).
- **Day 1 Unit & Web Slice Tests Written:**
  - `MoneyUtilsTest`, `CorrelationIdFilterTest`, `GlobalExceptionHandlerTest`, `MonthlyBudgetDomainTest`, and `SystemHealthControllerTest` (`@WebMvcTest`).

### Upcoming Days
- **Day 2:** Spring Security 6 JWT access/refresh token rotation, Redis JTI blacklist, RBAC, and IDOR ownership guards.
- **Day 3:** Category, Expense, and Budget CRUD APIs, `@Version` optimistic lock concurrency handling, and Redis/MySQL `Idempotency-Key` protection.
- **Days 4–10:** JPA Specifications + composite index tuning (`EXPLAIN ANALYZE`), Redis cache-aside + rate limiting, `CompletableFuture` CSV bulk pipeline, Transactional Outbox + Kafka DLT alerts, LocalStack S3 receipts, Testcontainers + 80%+ JaCoCo gate, Docker/CI, and benchmarks/ADRs.

---

## Local Run Prerequisites & Commands

> **Environment Note:** Compiling requires JDK 17+ and Maven. Running MySQL 8 and Redis 7 containers requires Docker Desktop / OrbStack / Colima (`docker compose`).

```bash
# 1. Start MySQL 8 and Redis 7
docker compose up -d mysql redis

# 2. Run unit & web-slice tests
mvn test

# 3. Start the Spring Boot API (validates Flyway V1 schema against MySQL)
mvn spring-boot:run

# 4. Verify Day 1 endpoints
# Swagger UI: http://localhost:8080/swagger-ui.html
# System Ping: curl -i http://localhost:8080/api/v1/system/ping
# ProblemDetail check: curl -i "http://localhost:8080/api/v1/system/ping?simulateError=true"
```
