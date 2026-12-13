# Expense Tracker REST API — SDE-2 Backend Upgrade & 10-Day Execution Plan

> **Target Role:** SDE-2 Java Backend Engineer (~5 YOE, Product-Driven Companies)  
> **Current Repo State:** Empty skeleton ([pom.xml](pom.xml) and [.gitignore](.gitignore) are 0 bytes; Git is not initialized yet)  
> **Goal:** Upgrade the Expense Tracker from a junior-looking CRUD API into a production-grade Java 17 / Spring Boot 3 backend that genuinely demonstrates 5 YOE engineering depth—and cleanly set up your Capstone project to cover the remaining distributed-systems and AI skills on your resume.

---

## 1. Resume & Current Project Audit (Honest 5 YOE Gap Analysis)

### What Is Strong in Your Resume
- **Solid Experience Base:** ~5 years at CSG International (Jan 2022 – Present) on an enterprise telecom billing system (`SingleView`), which signals high-volume, accuracy-critical domain experience.
- **Impact & Ownership:** Concrete metric (`50% → 17%` defect reduction), multi-instance HA/failover design, bulk CSV pipelines, Oracle SQL optimization, and mentoring.
- **Strong Core Skills List:** Java 8/11/17, Spring Boot, JPA/Hibernate, `CompletableFuture`, Multithreading, SOLID/Design Patterns (Factory, Strategy, Singleton), MySQL/Oracle/PostgreSQL, Redis, Apache Kafka, Docker, AWS (EC2, S3), CI/CD, and AI/RAG/MCP.

### Red Flags & Gaps to Fix Immediately
1. **Unfinished / Present-Tense Project Framing:**
   - Your resume uses *"Building..."*, *"Implementing..."*, *"Writing..."*, and the repository is currently empty while your GitHub link points to your profile root (`https://github.com/SecretSenator`) rather than the dedicated repository.
   - **Fix:** Complete the build, deploy/containerize it, measure real benchmarks, link the exact repository URL, and rewrite bullets in completed, metric-backed past tense.
2. **CRUD Depth vs. 5 YOE Expectations:**
   - Standard JWT + CRUD + Redis `@Cacheable` + JUnit reads like a **0–2 YOE portfolio project**.
   - At **5 YOE (SDE-2)**, interviewers probe **concurrency & race conditions, financial data integrity, idempotency, schema migrations, SQL execution plans, cache invalidation/stampede, rate limiting, async pipelines, outbox/Kafka reliability, observability, and real Testcontainers integration testing**.
3. **Resume Skills Missing from Projects:**
   - Your Core Skills list **Apache Kafka**, **`CompletableFuture` / Multithreading**, **Design Patterns (Factory, Strategy, Singleton)**, **AWS (S3, EC2)**, **CI/CD**, **PostgreSQL**, **Microservices / HLD / LLD**, and **LLMs / RAG / Agentic AI / MCP Servers**—yet your Expense Tracker doesn't touch most of them, and your second project is a 2021–2022 Node.js college IoT app.
4. **Frontend Stack Mismatch (`Angular` vs `React`):**
   - Your Core Skills list **React / React.js**, your 2021–2022 project lists **React**, yet Expense Tracker lists **Angular**.
   - **Fix:** Remove **Angular** from the Expense Tracker resume line. For a 5 YOE Java Backend role, interviewers do not expect a frontend in an API repo—focus 100% on backend rigor, OpenAPI/Swagger, and Postman/HTTP suites (and save React for your Capstone dashboard if you want a UI).

---

## 2. Two-Project Skill Coverage Strategy (Expense Tracker + Capstone)

Do **not** force Expense Tracker into fake microservices. A single, rock-solid **Modular Monolith** with deep production engineering is far stronger in interviews than 4 toy microservices—especially when paired with a true distributed **Capstone** afterward.

| Resume Skill / Knowledge Area | Covered in **Expense Tracker** (Project 1) | Covered in **Capstone** (Project 2) |
| :--- | :--- | :--- |
| **Java 17 & Modern Idioms** | `record` DTOs, `BigDecimal`, `YearMonth`, Streams, `Optional`, sealed result/error types | Same + reactive/virtual threads & pattern matching |
| **Spring Boot 3 / MVC / REST** | Layered modular design, API versioning (`/api/v1`), DTO validation, RFC 7807 `ProblemDetail`, OpenAPI 3 | Spring Cloud Gateway + inter-service REST/gRPC clients |
| **Spring Security / JWT / OAuth2** | Stateless JWT + Refresh Token Rotation, Redis JTI Blacklist, RBAC, IDOR ownership checks | OAuth2 / OIDC Resource Server + Gateway token propagation |
| **SOLID & Design Patterns** | **Strategy + Factory** (`ExportStrategyFactory` for CSV/JSON, `AlertRuleStrategy`), **Singleton** beans | Saga Orchestrator/State Machine, Decorator/Adapter for AI/payment providers |
| **Concurrency & `CompletableFuture`** | Bounded `ThreadPoolTaskExecutor` + MDC propagation, parallel dashboard fetch, async bulk CSV import | Distributed locking (**Redisson**), high-throughput concurrent order/wallet handling |
| **Financial Integrity & Locking** | `BigDecimal` (`DECIMAL(19,4)`), Optimistic Locking (`@Version`) on budgets, `Idempotency-Key` | Double-entry ledger + Saga compensating transactions |
| **SQL & Optimization (MySQL / Postgres)** | **MySQL** + **Flyway**, JPA `Specification`, N+1 prevention, composite indexes, `EXPLAIN ANALYZE`, keyset pagination | **PostgreSQL** (`pgvector`, JSONB, partitioning / read-replica concepts) |
| **Redis** | Cache-aside monthly/category summaries, deterministic eviction, TTL+jitter, **Rate Limiting**, JWT blacklist | Distributed Locks (Redisson), shared session/idempotency store |
| **Apache Kafka & Reliability** | **Transactional Outbox Pattern** → Kafka (`budget.alerts.v1`), idempotent consumer, retries + **DLT** | Multi-service **Kafka Choreography/Orchestration Saga**, schema evolution |
| **Testing & Code Quality** | JUnit 5, Mockito, `@WebMvcTest`, `@DataJpaTest`, **Testcontainers** (MySQL/Redis/Kafka), **JaCoCo 80%+** | Contract testing, chaos/fault-injection tests, load tests (k6) |
| **DevOps, Cloud & Observability** | Multi-stage non-root `Dockerfile`, `docker-compose`, **GitHub Actions CI**, Actuator/Micrometer/MDC JSON logs, **AWS S3 (LocalStack)** receipts/exports | **AWS EC2 / RDS / S3** live deployment, Prometheus + Grafana dashboards, Resilience4j |
| **Microservices, HLD/LLD & AI/RAG/MCP** | Clean LLD + ADRs + C4 diagram in README | **Multi-service Microservices + Resilience4j + RAG + MCP Server** |

---

## 3. What to Add to Expense Tracker (Production Upgrade Checklist)

### A. Domain & Financial Engineering (SDE-2 Must-Haves)
- **Money Precision:** Use `BigDecimal` mapped to `DECIMAL(19,4)` with `RoundingMode.HALF_UP` and an explicit `currency` column (e.g., `INR`, `USD`)—never `double`/`float`.
- **Optimistic Locking (`@Version`):** Prevent lost updates on `MonthlyBudget` (e.g., `spentAmount` or budget limit updates under concurrent requests). Handle `OptimisticLockingFailureException` cleanly (`409 Conflict` or bounded retry).
- **Idempotency Keys:** Support `Idempotency-Key` header on `POST /api/v1/expenses` (and bulk imports) stored in Redis/MySQL with payload hash verification so retries never create duplicate expenses.
- **Auditability & Soft Delete:** Spring Data JPA Auditing (`@CreatedDate`, `@LastModifiedDate`, `createdBy`) and safe deletion (`is_deleted` / `deleted_at`) so financial audit history isn't silently lost.

### B. Database Engineering & Query Performance (MySQL + Flyway)
- **Flyway Migrations:** `spring.jpa.hibernate.ddl-auto=validate` with versioned SQL scripts (`V1__init.sql`, `V2__indexes.sql`, `V3__outbox_and_import_jobs.sql`).
- **Dynamic Filtering + Pagination:** `JpaSpecificationExecutor` supporting date ranges, category, min/max amount, and search text. Implement **both** standard `Pageable` offset pagination and **Cursor/Keyset pagination** (`(expense_date, id) < (:lastDate, :lastId)`) for large histories.
- **N+1 Prevention & `EXPLAIN ANALYZE`:** Set `spring.jpa.open-in-view=false`, use `@EntityGraph` / `JOIN FETCH` / Spring record projections, tune HikariCP, and add composite indexes (e.g., `(user_id, expense_date, category_id)`). Document before/after `EXPLAIN ANALYZE` results in your README.

### C. Security Hardening (Spring Security 6)
- **Access + Refresh Token Rotation:** Short-lived JWT Access Token (15m) + rotating Refresh Token (7d) stored securely.
- **Immediate Logout / Revocation:** Store revoked JWT `jti` claims in **Redis** with TTL matching remaining token expiration.
- **RBAC + Object Ownership (IDOR Prevention):** Enforce `ROLE_USER` / `ROLE_ADMIN` plus explicit user ownership checks (`expense.userId == currentUserId`) on every read/update/delete.
- **Redis Rate Limiting:** Sliding-window or Token-Bucket rate limiter (Bucket4j + Redis or atomic Redis Lua/INCR) protecting `/api/v1/auth/**` and write APIs, returning `429 Too Many Requests` with `Retry-After` / `X-RateLimit-*` headers.

### D. Redis Caching Beyond Naive `@Cacheable`
- **Cache-Aside Summaries:** Cache monthly totals and category aggregations under structured keys (`summary:v1:{userId}:{yyyy-MM}`) using Jackson JSON serialization (`GenericJackson2JsonRedisSerializer` + `JavaTimeModule`), **not** Java default serialization.
- **Deterministic Invalidation:** Evict affected user-month cache keys whenever an expense is created, updated, deleted, or bulk-imported (handle month changes on update!).
- **Stampede Protection:** Add TTL + randomized jitter and document cache-miss vs cache-hit latency benchmarks.

### E. Concurrency, Design Patterns & Bulk CSV Pipeline (`CompletableFuture`)
- **Custom Thread Pool + MDC:** Configure `ThreadPoolTaskExecutor` (sized intentionally with bounded queue & `CallerRunsPolicy`) with an `MdcTaskDecorator` so `correlationId` carries into async worker threads.
- **Parallel Dashboard Aggregation:** Fetch monthly summary, category breakdown, and budget status concurrently via `CompletableFuture.allOf(...)` with `.orTimeout()` and safe error handling.
- **Async Bulk CSV Import (`POST /api/v1/expenses/import`):** Track `ImportJob` (`PENDING → PROCESSING → COMPLETED / PARTIAL_SUCCESS / FAILED`), validate rows in batches, save valid rows transactionally, and return structured per-row error details.
- **SOLID & Patterns (Explicitly Showcase Resume Skills):**
  - **Strategy + Factory:** `ExportStrategy` (`CsvExportStrategy`, `JsonExportStrategy`) wired via `ExportStrategyFactory` (`Map<ExportFormat, ExportStrategy>`), plus `BudgetAlertRuleStrategy`.

### F. Event-Driven Budget Alerts (Apache Kafka + Transactional Outbox)
- **Transactional Outbox Pattern:** When an expense pushes a monthly budget across **80% (Warning)** or **100% (Exceeded)**, write an `OutboxEvent` inside the **same DB transaction** as the expense (eliminating dual-write inconsistency).
- **Kafka Producer & Idempotent Consumer:** Scheduled/polled outbox relay publishes to `budget.alerts.v1` (Kafka KRaft in Docker). Consumer checks idempotency (`processed_events`), sends notification via MailHog, and uses `@RetryableTopic` with exponential backoff + **Dead Letter Topic (`budget.alerts.dlt`)**.

### G. Cloud Storage (AWS S3 via LocalStack), Observability & DevOps
- **S3 Receipt Attachments & Report Exports:** AWS SDK v2 (`S3Client` + `S3Presigner`) generating pre-signed upload/download URLs against **LocalStack** in `docker-compose.yml` (100% real AWS code, \$0 local execution).
- **Observability:** Spring Boot Actuator (`/actuator/health/liveness`, `/readiness`, `/prometheus`), Micrometer custom counters/timers (`expenses.created`, `cache.summary.latency`), and structured JSON logging (`logstash-logback-encoder`) with `correlationId`.
- **Testing & CI:** JUnit 5, Mockito, `@WebMvcTest`, `@DataJpaTest`, **Testcontainers** (`@ServiceConnection` for real MySQL, Redis, Kafka—no H2!), **JaCoCo** build gate at **80%+**, multi-stage non-root `Dockerfile`, and **GitHub Actions CI** (`.github/workflows/ci.yml`).

---

## 4. Structured 10-Day Learning & Build Plan

> **Daily Cadence (~3–4 hours/day):** Spend the first **45–60 min** learning the SDE-2 theory/interview concepts, **2 hours** implementing in `Expense-Tracker-App`, and **30 min** writing tests + committing clean, atomic Git commits.

### Day 1 — Foundation, Git Setup, Flyway & Domain Integrity
- **Learn (SDE-2 Concepts):**
  - Java 17 `record`s, `BigDecimal` financial arithmetic & rounding modes.
  - Why `ddl-auto=update` fails in production vs **Flyway** schema migrations.
  - RFC 7807 `ProblemDetail` for standardized REST error responses.
- **Build:**
  - Initialize Git (`git init`), create proper `.gitignore` and Spring Boot 3.3+ / Java 17 [pom.xml](pom.xml) (Web, JPA, Security, Validation, Flyway, MySQL, Redis, Kafka, Actuator, OpenAPI, Testcontainers, JaCoCo).
  - Create `docker-compose.yml` (MySQL 8, Redis 7).
  - Write Flyway `V1__init_schema.sql` (`users`, `categories`, `expenses`, `monthly_budgets`, `idempotency_records`) with `DECIMAL(19,4)` and `@Version` column.
  - Build `CorrelationIdFilter` (MDC), `GlobalExceptionHandler` (`ProblemDetail`), and Swagger/OpenAPI config.
- **Verify:** `docker compose up -d mysql redis`, app starts with `ddl-auto=validate`, Swagger UI accessible.

### Day 2 — Spring Security 6, JWT Rotation, Redis Blacklist & RBAC
- **Learn (SDE-2 Concepts):**
  - Spring Security 6 `SecurityFilterChain`, `OncePerRequestFilter`, `AuthenticationManager`.
  - Stateless JWT tradeoffs, Access vs Refresh token rotation, token revocation using Redis JTI blacklist, and **IDOR** prevention.
- **Build:**
  - `User` entity, `Role` enum (`ROLE_USER`, `ROLE_ADMIN`), `BCryptPasswordEncoder`.
  - `JwtService` (access + refresh tokens with `jti`), `JwtAuthenticationFilter`.
  - `AuthController` (`/api/v1/auth/register`, `/login`, `/refresh`, `/logout`), storing refresh tokens & revoked JTIs in Redis.
  - `@PreAuthorize` + service-level resource ownership guard.
- **Verify:** Unit tests for `JwtService`; `@WebMvcTest` / MockMvc tests verifying 401 unauthenticated, 403 cross-user access, refresh rotation, and post-logout token rejection.

### Day 3 — Core CRUD, Concurrency (`@Version`) & Idempotency Keys
- **Learn (SDE-2 Concepts):**
  - `@Transactional` boundaries, isolation levels (`READ_COMMITTED` vs `REPEATABLE_READ`), Lost Update problem.
  - **Optimistic Locking (`@Version`)** vs Pessimistic Locking (`PESSIMISTIC_WRITE`)—when to choose each.
  - Designing idempotent `POST` APIs (`Idempotency-Key` + request payload hash).
- **Build:**
  - CRUD endpoints & services for Categories, Expenses, and Monthly Budgets.
  - Maintain `MonthlyBudget.spentAmount` safely using `@Version` optimistic locking with graceful `409 Conflict` / retry handling.
  - `IdempotencyService` (Redis/MySQL) ensuring duplicate `POST /expenses` retries return the original `201` response without double-inserting, and conflicting payloads with the same key return `422/409`.
- **Verify:** Multi-threaded concurrency test (`ExecutorService` + `CountDownLatch`) hitting budget updates and duplicate idempotency keys simultaneously.

### Day 4 — JPA Specifications, Cursor Pagination & MySQL Query Tuning
- **Learn (SDE-2 Concepts):**
  - N+1 query root causes, why `open-in-view` should be `false`, `@EntityGraph` vs `JOIN FETCH` vs DTO projections.
  - Offset pagination (`LIMIT/OFFSET` degradation at high offsets) vs **Cursor/Keyset pagination**.
  - MySQL B-Tree composite indexes (leftmost prefix rule), reading `EXPLAIN ANALYZE`, HikariCP pool sizing.
- **Build:**
  - `ExpenseSpecification` for dynamic multi-criteria filtering (`dateRange`, `categoryId`, `minAmount`, `maxAmount`, `search`).
  - Both `Pageable` offset endpoint and `/api/v1/expenses/feed` keyset/cursor pagination endpoint.
  - Flyway `V2__query_optimization_indexes.sql` adding composite indexes `(user_id, is_deleted, expense_date, id)` and `(user_id, category_id, expense_date)`.
  - Optimized JPQL/SQL aggregation queries for monthly summaries and category breakdowns.
- **Verify:** Seed 50,000+ test rows; verify zero N+1 queries in SQL logs; capture `EXPLAIN ANALYZE` execution time before & after indexing (save numbers for README).

### Day 5 — Redis Caching Depth & Distributed Rate Limiting
- **Learn (SDE-2 Concepts):**
  - Cache-Aside vs Write-Through; **Cache Stampede**, **Cache Avalanche** (TTL + jitter), and **Cache Penetration**.
  - Redis serialization pitfalls (`JdkSerializationRedisSerializer` vs Jackson JSON + `JavaTimeModule`).
  - Rate Limiting algorithms: Fixed Window, Sliding Window Log/Counter, Token Bucket (Bucket4j).
- **Build:**
  - Configure `RedisTemplate` & `RedisCacheManager` with `GenericJackson2JsonRedisSerializer` + TTL + random jitter.
  - Cache monthly summaries and category aggregations (`summary:{userId}:{yyyy-MM}`); implement deterministic cache eviction on expense create/update/delete/import (evicting both old and new month on date edits!).
  - Implement Redis-backed Rate Limiter filter (Bucket4j + Redis or atomic Redis Lua script) protecting `/auth/**` and `/expenses/**` with `429` + `Retry-After` headers.
- **Verify:** Integration tests confirming cache hit skips DB, mutation evicts stale cache, and exceeding threshold triggers `429`. Record MySQL vs Redis p95 latency comparison.

### Day 6 — `CompletableFuture`, Design Patterns & Async Bulk CSV Import
- **Learn (SDE-2 Concepts):**
  - `ThreadPoolExecutor` sizing (CPU-bound vs IO-bound), queue capacity, rejection policies, and **MDC propagation** across threads.
  - `CompletableFuture` composition, timeouts (`orTimeout`), and exception handling (`handle`/`exceptionally`).
  - **Strategy + Factory patterns** in Spring (`Map<Enum, Strategy>` constructor injection).
- **Build:**
  - `AsyncConfig` with bounded `ThreadPoolTaskExecutor` + `MdcTaskDecorator`.
  - `ExportStrategy` (`CsvExportStrategy`, `JsonExportStrategy`) + `ExportStrategyFactory`.
  - Parallel `/api/v1/dashboard` endpoint merging monthly summary, category breakdown, and budget utilization concurrently via `CompletableFuture`.
  - `POST /api/v1/expenses/import`: Async CSV bulk ingestion creating an `ImportJob` (`PENDING → PROCESSING → COMPLETED/FAILED`), batching inserts, and storing row-level validation failures.
- **Verify:** Unit tests for strategies & CSV validation; integration test importing a 5,000-row CSV (including malformed rows) and polling job status until completion.

### Day 7 — Apache Kafka Event-Driven Alerts + Transactional Outbox
- **Learn (SDE-2 Concepts):**
  - The Dual-Write Problem (why calling Kafka inside `@Transactional` breaks consistency) and the **Transactional Outbox Pattern**.
  - Kafka internals: partitions, consumer group rebalancing, manual acks, idempotent consumers, and **Dead Letter Topics (DLT)**.
- **Build:**
  - Add Kafka (KRaft mode—no Zookeeper) + MailHog to `docker-compose.yml`.
  - Flyway `V3__outbox_and_notifications.sql` (`outbox_events`, `notification_logs`, `processed_events`).
  - Persist `BudgetThresholdCrossed` outbox event (80% warning / 100% exceeded) atomically when expenses update monthly totals.
  - Outbox publisher (`@Scheduled` with batch lock/skip-locked) → Kafka topic `budget.alerts.v1`.
  - Idempotent Kafka Consumer dispatching alert email to MailHog, configured with `@RetryableTopic` exponential backoff and `budget.alerts.dlt`.
- **Verify:** Testcontainers Kafka integration test verifying atomic DB+outbox persistence, consumer idempotency on duplicate events, and DLT routing on simulated failure.

### Day 8 — AWS S3 (LocalStack), Observability & Structured Logging
- **Learn (SDE-2 Concepts):**
  - Pre-signed S3 URL architecture (direct client-to-S3 or backend-mediated upload, avoiding JVM memory bloat).
  - Production observability: Actuator probes (`liveness`/`readiness`), Micrometer RED metrics, structured JSON logs for log aggregation.
- **Build:**
  - Add LocalStack (`SERVICES=s3`) to `docker-compose.yml`.
  - Integrate AWS SDK v2 (`S3Client`, `S3Presigner`) for receipt attachment upload (`POST /api/v1/expenses/{id}/receipt`) and pre-signed download URLs for receipts & CSV exports.
  - Add `logstash-logback-encoder` JSON logging with `correlationId` & `userId` in MDC; expose `/actuator/prometheus` with custom Micrometer counters (`expenses.created.total`, `budget.alerts.triggered.total`).
- **Verify:** Upload/retrieve a receipt via LocalStack S3 pre-signed URL; inspect JSON logs and `/actuator/prometheus` output.

### Day 9 — 80%+ Test Coverage (Testcontainers + JaCoCo), Docker & CI/CD
- **Learn (SDE-2 Concepts):**
  - Why **Testcontainers** beats H2 (SQL dialect parity, real Redis eviction, real Kafka offsets).
  - Multi-stage Docker builds, non-root containers, JVM container awareness (`-XX:MaxRAMPercentage=75.0`).
- **Build:**
  - Complete unit tests (JUnit 5 + Mockito + AssertJ) and full integration test suite using **Testcontainers** (`@ServiceConnection` for MySQL, Redis, Kafka, LocalStack).
  - Configure **JaCoCo** Maven plugin with `check` goal failing the build below **80% line & branch coverage**.
  - Write production multi-stage `Dockerfile` + full `docker-compose.yml` + `.github/workflows/ci.yml` (runs `mvn verify`, enforces JaCoCo 80%+, builds Docker image).
- **Verify:** `mvn clean verify` passes cleanly at ≥ 80% coverage; `docker compose up --build` starts the entire ecosystem smoothly.

### Day 10 — Benchmarks, Architecture Docs (ADRs), Resume Update & Mock Pitch
- **Learn (SDE-2 Concepts):**
  - Structuring a 5-minute architecture walkthrough and defending trade-offs in SDE-2 interviews.
- **Build:**
  - Run simple load/latency tests (e.g., `k6` or `wrk`/`hey`) to record concrete numbers: MySQL query vs Redis cache hit latency, indexed vs non-indexed filter speed, CSV bulk import throughput.
  - Write a recruiter-ready `README.md` with:
    - System architecture diagram (Mermaid), ERD, API contract summary.
    - Benchmark table (exact measured p95 latency & query timings).
    - Local setup (`docker compose up`) & Postman/HTTP collection.
  - Add 4 concise Architecture Decision Records under `docs/adr/`:
    1. `001-transactional-outbox-over-direct-kafka.md`
    2. `002-optimistic-locking-and-idempotency.md`
    3. `003-redis-cache-aside-and-rate-limiting.md`
    4. `004-cursor-vs-offset-pagination.md`
  - **Update Resume** (replace Angular, link the exact GitHub repo, switch to past-tense impact bullets with your measured benchmarks & JaCoCo coverage).
- **Verify:** Clean clone test in a fresh folder (`docker compose up --build`) + verify every claim on your resume exists in the repo.

---

### Fast-Track Option: 7-Day Sprint Mapping
If you have only **7 days** before interviews start:
- **Day 1:** Day 1 (Setup + Flyway + Domain + Exception handling) + Day 2 core (Security + JWT + RBAC).
- **Day 2:** Day 2 finish (Redis JTI blacklist + tests) + Day 3 (CRUD + `@Version` Optimistic Locking + `Idempotency-Key`).
- **Day 3:** Day 4 (Specifications, N+1 prevention, Composite Indexes, `EXPLAIN`, Cursor pagination).
- **Day 4:** Day 5 (Redis Cache-Aside + deterministic invalidation + Redis Rate Limiting).
- **Day 5:** Day 6 (`CompletableFuture` parallel dashboard + Strategy/Factory + Async CSV Bulk Import).
- **Day 6:** Day 7 (Kafka Budget Alerts + Transactional Outbox + DLT) + Actuator/JSON logging.
- **Day 7:** Day 9 + Day 10 (Testcontainers + JaCoCo 80%+ + Multi-stage Docker + GitHub Actions CI + README/ADRs + Resume update).  
*(Defer AWS S3 LocalStack receipt storage to Day 8 bonus or your Capstone project.)*

---

## 5. Next Step After Completion: Capstone Project Blueprint

Once `Expense-Tracker-App` is shipped and merged, replace the 2021–2022 IoT college project on your resume with a **Distributed Microservices + AI Capstone** that covers every remaining 5 YOE / SDE-2 skill on your resume:

- **Suggested Concept:** **Distributed FinTech Wallet & Settlement Platform with AI Financial Copilot** (natural evolution from Expense Tracker!).
- **Tech Stack & Skills Covered (Zero Overlap Waste):**
  1. **Microservices Architecture:** API Gateway (`Spring Cloud Gateway`) + `Wallet/Ledger Service` + `Transaction/Saga Orchestrator Service` + `AI Copilot Service`.
  2. **Resilience & High Availability:** `Resilience4j` (Circuit Breaker, Retry, Bulkhead, Timeout), multi-instance load balancing, **Redisson Distributed Locks** for wallet transfers.
  3. **Distributed Transactions:** **Kafka Saga Pattern** (orchestration/choreography with compensating entries) + Double-Entry Ledger in **PostgreSQL**.
  4. **AI / RAG / MCP (Closes Your Biggest Resume Gap!):**
     - **RAG Pipeline** over transaction policies / spending insights using **PostgreSQL (`pgvector`)** + Spring AI / LLM embeddings.
     - **MCP Server** (Java/Spring AI or Python/TypeScript MCP) exposing read-only ledger/budget analytics tools to an agentic workflow—directly backing the *LLMs, RAG, Agentic AI, MCP Servers* claims on your resume!
  5. **Cloud & Frontend:** Minimal **React** dashboard (matching *React / React.js* in your resume!) + AWS deployment (**EC2, RDS/Docker, S3**) via CI/CD.

---

## 6. Target Resume Bullets (After Completing This 10-Day Plan)

Use this structure once you have built and verified the metrics in this repo (replace `[X]` with your real measured numbers from Day 9–10):

> **Expense Tracker & Budget Alert Platform (Java Backend)** | *Java 17, Spring Boot 3, Spring Security, JWT, Spring Data JPA, MySQL, Flyway, Redis, Apache Kafka, CompletableFuture, AWS S3 (LocalStack), JUnit 5, Mockito, Testcontainers, Docker, GitHub Actions* | [GitHub Repo]
> - Engineered a multi-user expense and budget management REST API using Java 17 and Spring Boot 3 with Flyway migrations, stateless JWT rotation, Redis token blacklisting, RBAC, and `Idempotency-Key` enforcement with optimistic locking (`@Version`) for concurrent financial consistency.
> - Reduced query latency by `[X]%` (`[X]ms → [Y]ms` p95) on `[N]k+` records using composite MySQL indexing (`EXPLAIN ANALYZE`), JPA Specifications, keyset pagination, and Redis cache-aside aggregations with deterministic invalidation and distributed rate limiting.
> - Implemented `CompletableFuture`-based async CSV bulk ingestion (Strategy/Factory patterns) and event-driven budget alerts via the Transactional Outbox pattern and Apache Kafka (with exponential retry + DLT), storing receipts via AWS S3 pre-signed URLs.
> - Enforced `[X]%+` code coverage (JaCoCo) across unit and Testcontainers integration tests (MySQL, Redis, Kafka), packaged with a multi-stage non-root Docker setup and automated GitHub Actions CI pipeline.
