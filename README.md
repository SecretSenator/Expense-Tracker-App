# Expense Tracker REST API

A multi-user expense and monthly budget tracking backend built with **Java 17** and **Spring Boot 3**, backed by **MySQL 8.4**, **Flyway** schema migrations, and **Redis**.

> For the full multi-day architecture roadmap and upcoming features, see [PROJECT_PLAN.md](PROJECT_PLAN.md available locally).

---

## What Has Been Built So Far

### 1. Project & Build Setup
- Initialized Git (`main`) with [.gitignore](.gitignore) and [.env.example](.env.example).
- Configured Spring Boot `3.4.5` (compiling to Java 17 bytecode via `--release 17`) in [pom.xml](pom.xml) with Web, Validation, Data JPA, Security, JWT (`jjwt`), Flyway (`flyway-core` + `flyway-mysql`), MySQL Connector/J, Data Redis, Spring Kafka (auto-startup disabled for now), Actuator, SpringDoc OpenAPI, Testcontainers, JaCoCo, and explicit ByteBuddy Java 21 test agent configuration.

### 2. Database Schema & Domain Model
- Created Flyway migration [V1__init_schema.sql](src/main/resources/db/migration/V1__init_schema.sql) defining:
  - `users`, `categories` (with 10 seeded default categories), `expenses`, `monthly_budgets`, and `idempotency_records`.
  - Financial precision using `DECIMAL(19,4)`, optimistic locking `version` columns, soft-delete flags, and generated scope keys to enforce uniqueness safely in MySQL 8.
- Added [init-local-mysql.sql](src/main/resources/db/bootstrap/init-local-mysql.sql) for one-time local MySQL user/database setup and enabled `createDatabaseIfNotExist=true` in [application.yml](src/main/resources/application.yml) so Flyway can auto-create all tables on startup.
- Implemented JPA entities under `src/main/java/com/aryan/expensetracker/domain/entity/` (`User`, `Category`, `Expense`, `MonthlyBudget`, `IdempotencyRecord`, `BaseAuditableEntity`, `Role`, `PaymentMethod`).

### 3. API Foundation, Diagnostics & Tests
- Built [MoneyUtils.java](src/main/java/com/aryan/expensetracker/common/util/MoneyUtils.java) (`BigDecimal` scale-4 `HALF_UP` rounding and currency normalization).
- Built [CorrelationIdFilter.java](src/main/java/com/aryan/expensetracker/common/web/CorrelationIdFilter.java) (MDC `X-Correlation-Id` tracking) and [GlobalExceptionHandler.java](src/main/java/com/aryan/expensetracker/common/exception/GlobalExceptionHandler.java) (RFC 7807 `ProblemDetail` error responses).
- Built [DatabaseConnectionFailureAnalyzer.java](src/main/java/com/aryan/expensetracker/config/DatabaseConnectionFailureAnalyzer.java) (registered in [spring.factories](src/main/resources/META-INF/spring.factories)) to give clear troubleshooting steps when MySQL is stopped or uninitialized.
- Added [JpaAuditingConfig.java](src/main/java/com/aryan/expensetracker/config/JpaAuditingConfig.java), [OpenApiConfig.java](src/main/java/com/aryan/expensetracker/config/OpenApiConfig.java), and [SystemHealthController.java](src/main/java/com/aryan/expensetracker/common/web/SystemHealthController.java).

### 4. Security, JWT Rotation, Redis Blacklist & RBAC (Day 2)
- Replaced baseline security config with stateless [SecurityConfig.java](src/main/java/com/aryan/expensetracker/config/SecurityConfig.java) (`@EnableMethodSecurity`, `BCryptPasswordEncoder`, `AuthenticationManager`, RFC 7807 `401`/`403` security handlers).
- Implemented [JwtService.java](src/main/java/com/aryan/expensetracker/security/JwtService.java) (HS256 access/refresh tokens carrying `jti`, `sid`, `uid`, `role`, `token_type`) and [JwtAuthenticationFilter.java](src/main/java/com/aryan/expensetracker/security/JwtAuthenticationFilter.java) (with MDC `userId` propagation and fail-closed revocation checks).
- Implemented [RedisTokenStore.java](src/main/java/com/aryan/expensetracker/security/RedisTokenStore.java) storing active refresh sessions (`auth:refresh:session:{sid}`), revoked JTIs (`auth:blacklist:jti:{jti}` with remaining TTL), and an atomic Redis Lua script for refresh-token rotation + replay/reuse detection.
- Built [AuthController.java](src/main/java/com/aryan/expensetracker/auth/web/AuthController.java) (`/api/v1/auth/register`, `/login`, `/refresh`, `/logout`, `/me`) and [AuthService.java](src/main/java/com/aryan/expensetracker/auth/service/AuthService.java).
- Implemented object-level IDOR ownership & RBAC enforcement via [ResourceAccessGuard.java](src/main/java/com/aryan/expensetracker/security/ResourceAccessGuard.java), [UserController.java](src/main/java/com/aryan/expensetracker/user/web/UserController.java) (`/api/v1/users/{userId}`), and [AdminUserController.java](src/main/java/com/aryan/expensetracker/user/web/AdminUserController.java) (`/api/v1/admin/users`).

### 5. Core CRUD, Optimistic Locking (`@Version`) & Idempotency (Day 3)
- Implemented Spring Data JPA repositories ([CategoryRepository.java](src/main/java/com/aryan/expensetracker/domain/repository/CategoryRepository.java), [ExpenseRepository.java](src/main/java/com/aryan/expensetracker/domain/repository/ExpenseRepository.java), [MonthlyBudgetRepository.java](src/main/java/com/aryan/expensetracker/domain/repository/MonthlyBudgetRepository.java), [IdempotencyRecordRepository.java](src/main/java/com/aryan/expensetracker/domain/repository/IdempotencyRecordRepository.java)) with `@EntityGraph` / `JOIN FETCH` association loading.
- Built [CategoryController.java](src/main/java/com/aryan/expensetracker/category/web/CategoryController.java) & [CategoryService.java](src/main/java/com/aryan/expensetracker/category/service/CategoryService.java) (`/api/v1/categories`) supporting system-seeded + user-owned categories, soft-delete restoration, and reference checks.
- Built [MonthlyBudgetController.java](src/main/java/com/aryan/expensetracker/budget/web/MonthlyBudgetController.java), [MonthlyBudgetService.java](src/main/java/com/aryan/expensetracker/budget/service/MonthlyBudgetService.java), and [BudgetSpendingTracker.java](src/main/java/com/aryan/expensetracker/budget/service/BudgetSpendingTracker.java) (`/api/v1/budgets`) reconciling existing period expenses and maintaining overall + per-category `spentAmount` with deterministic lock ordering.
- Implemented [OptimisticLockRetryExecutor.java](src/main/java/com/aryan/expensetracker/common/concurrency/OptimisticLockRetryExecutor.java) running bounded `PROPAGATION_REQUIRES_NEW` retries outside the transaction boundary on `@Version` conflicts and surfacing `409 OPTIMISTIC_LOCK_CONFLICT` on exhaustion or explicit stale version.
- Built two-tier (Redis + MySQL) [IdempotencyService.java](src/main/java/com/aryan/expensetracker/idempotency/IdempotencyService.java) and [RedisIdempotencyCache.java](src/main/java/com/aryan/expensetracker/idempotency/RedisIdempotencyCache.java) for [ExpenseController.java](src/main/java/com/aryan/expensetracker/expense/web/ExpenseController.java) & [ExpenseService.java](src/main/java/com/aryan/expensetracker/expense/service/ExpenseService.java) (`/api/v1/expenses`), replaying identical retries (`201` + `X-Idempotency-Replayed: true`) and rejecting payload conflicts with `409 IDEMPOTENCY_CONFLICT`.
- Verified 68 unit, `@WebMvcTest`, and multi-threaded `ExecutorService`/`CountDownLatch` concurrency test cases passing (`Day3ConcurrencyTest`, `IdempotencyServiceTest`, `RedisIdempotencyCacheTest`, `OptimisticLockRetryExecutorTest`, `CategoryServiceTest`, `MonthlyBudgetServiceTest`, `ExpenseServiceTest`, `ExpenseBudgetCategoryWebMvcTest`, plus Day 1–2 suites).

### 6. JPA Specifications, Keyset Pagination & MySQL Query Tuning (Day 4)
- Implemented dynamic multi-criteria filtering via [ExpenseSpecification.java](src/main/java/com/aryan/expensetracker/domain/repository/ExpenseSpecification.java) and [ExpenseFilterCriteria.java](src/main/java/com/aryan/expensetracker/expense/dto/ExpenseFilterCriteria.java) (`startDate`, `endDate`, `categoryId`, `minAmount`, `maxAmount`, `search` across `description`/`merchant` with escaped `!`/`%`/`_` `LIKE` wildcards, `paymentMethod`, and `currency`) with strict user isolation, soft-delete filtering, and sort-field allowlisting in [ExpenseService.java](src/main/java/com/aryan/expensetracker/expense/service/ExpenseService.java).
- Eliminated N+1 queries on offset pagination (`GET /api/v1/expenses`) via `@EntityGraph(attributePaths = {"category", "user"})` on [ExpenseRepository.java](src/main/java/com/aryan/expensetracker/domain/repository/ExpenseRepository.java), and implemented keyset/cursor pagination (`GET /api/v1/expenses/feed`) via [ExpenseQueryRepositoryImpl.java](src/main/java/com/aryan/expensetracker/domain/repository/ExpenseQueryRepositoryImpl.java), [ExpenseCursor.java](src/main/java/com/aryan/expensetracker/expense/dto/ExpenseCursor.java), and [CursorPageResponse.java](src/main/java/com/aryan/expensetracker/common/web/CursorPageResponse.java) using a JPA Criteria DTO projection (`size + 1` fetch, zero `COUNT(*)`, no `users` join).
- Added single-query JPQL aggregation projections (`summarizeByCurrency`, `summarizeByCategory`) and [ExpenseAnalyticsService.java](src/main/java/com/aryan/expensetracker/expense/service/ExpenseAnalyticsService.java) powering `GET /api/v1/expenses/summary` and `GET /api/v1/expenses/summary/categories` with currency-grouped `BigDecimal` math and per-currency category share percentages.
- Created Flyway migration [V2__query_optimization_indexes.sql](src/main/resources/db/migration/V2__query_optimization_indexes.sql) adding composite B-Tree indexes `idx_expenses_user_deleted_date_id`, `idx_expenses_user_deleted_category_date_id`, and covering index `idx_expenses_user_deleted_date_summary`, alongside HikariCP prepared-statement cache tuning and `max-page-size: 100` in [application.yml](src/main/resources/application.yml).
- Verified zero N+1 SQL statements (`2` SQLs for offset `Page`, `1` SQL per cursor feed page, `1` SQL per summary/breakdown query) via Hibernate `Statistics` in [Day4MySqlQueryTuningIT.java](src/test/java/com/aryan/expensetracker/integration/Day4MySqlQueryTuningIT.java), plus 78 unit & `@WebMvcTest` tests passing (`ExpenseCursorTest`, `ExpenseSpecificationTest`, `ExpenseAnalyticsServiceTest`, updated `ExpenseServiceTest` & `ExpenseBudgetCategoryWebMvcTest`).

#### MySQL 8.4 `EXPLAIN ANALYZE` Benchmarks (55,000 Rows: 50k Active + 1k Deleted for User 1, 4k for User 2)
| Query Scenario | Before `V2` (`V1` Schema) | After `V2` Indexes | Plan & Improvement |
| :--- | :--- | :--- | :--- |
| Deep page at row 40,000 (`OFFSET 40000` vs Keyset Cursor) | `47.2 ms` (`OFFSET 40000`) | `0.0424 ms` (Keyset Cursor) / `37.9 ms` (`OFFSET`) | `Index range scan` on `idx_expenses_user_deleted_date_id` (~1,113x faster vs `V1` offset) |
| Category + 6-month date range feed (`LIMIT 20`) | `8.98 ms` (`Index Merge Intersection` + filesort) | `0.0499 ms` | `Index range scan` stopping after 20 rows (~180x faster) |
| Monthly summary (`GROUP BY currency`, Dec 2026) | `22.0 ms` (51k-row `idx_expenses_user_id` scan) | `0.908 ms` | `Covering index range scan` on `idx_expenses_user_deleted_date_summary` (~24x faster) |
| Category breakdown (`GROUP BY category_id, currency`, Dec 2026) | `23.7 ms` (51k-row scan + 2,138 category lookups) | `1.29 ms` | `Covering index range scan` on `idx_expenses_user_deleted_date_summary` (~18x faster) |

### 7. Redis Caching Depth & Distributed Rate Limiting (Day 5)
- Configured [RedisConfig.java](src/main/java/com/aryan/expensetracker/config/RedisConfig.java) (`@EnableCaching`, `RedisTemplate<String, Object>`, `RedisCacheManager`) with a dedicated `GenericJackson2JsonRedisSerializer` (`JavaTimeModule`, ISO-8601 dates, `BigDecimal` float precision, and constrained `BasicPolymorphicTypeValidator` without mutating the MVC `ObjectMapper`) and randomized TTL jitter via [CacheProperties.java](src/main/java/com/aryan/expensetracker/cache/CacheProperties.java) (`app.cache.*` in [application.yml](src/main/resources/application.yml)).
- Implemented cache-aside analytics caching in [ExpenseSummaryCache.java](src/main/java/com/aryan/expensetracker/cache/ExpenseSummaryCache.java) and [RedisExpenseSummaryCache.java](src/main/java/com/aryan/expensetracker/cache/RedisExpenseSummaryCache.java) under `summary:v1:{userId}:{yyyy-MM}:monthly:{currency}` and `summary:v1:{userId}:{yyyy-MM}:categories:{currency}` (plus bounded custom date-range keys), featuring:
  - Per-key `SET NX PX` stampede coalescing with atomic Lua lock release and graceful fallback to MySQL on Redis errors.
  - Scan-free deterministic eviction via Lua index sets (`summary:v1:idx:{userId}:{yyyy-MM}` / `user` / `user-wide`), invoked post-commit in [ExpenseService.java](src/main/java/com/aryan/expensetracker/expense/service/ExpenseService.java) (evicting both old and new months on date edits and skipping replay no-ops) and [CategoryService.java](src/main/java/com/aryan/expensetracker/category/service/CategoryService.java) (evicting user summaries after commit on category rename).
  - Non-transactional outer read paths in [ExpenseAnalyticsService.java](src/main/java/com/aryan/expensetracker/expense/service/ExpenseAnalyticsService.java) (`TransactionTemplate` scoped inside the cache-miss loader) so Redis cache hits acquire zero HikariCP JDBC connections (`0` SQL statements).
- Implemented distributed Redis Token Bucket rate limiting via [RedisRateLimiter.java](src/main/java/com/aryan/expensetracker/ratelimit/RedisRateLimiter.java) (atomic Lua script using exact `capacity * windowMs` integer scaling, `PEXPIRE` cleanup, fail-open on Redis errors, and Micrometer counters) and [RateLimitFilter.java](src/main/java/com/aryan/expensetracker/ratelimit/RateLimitFilter.java) wired after `JwtAuthenticationFilter` in [SecurityConfig.java](src/main/java/com/aryan/expensetracker/config/SecurityConfig.java).
  - Enforces IP-scoped quotas on `/api/v1/auth/**` (`10/min`) and user-scoped quotas on `/api/v1/expenses/**`, `/api/v1/budgets/**`, and `/api/v1/categories/**` (`30/min` writes, `120/min` reads), returning `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset`, and `429 Too Many Requests` (`Retry-After` + RFC 7807 `RATE_LIMIT_EXCEEDED`).
- Verified 95 unit & `@WebMvcTest` tests (`RedisConfigSerializationTest`, `RedisExpenseSummaryCacheTest`, `RedisRateLimiterTest`, `RateLimitFilterTest`, updated service & security slice tests) plus real MySQL 8.4 + Redis 8.12 integration verification in [Day5RedisCacheAndRateLimitIT.java](src/test/java/com/aryan/expensetracker/integration/Day5RedisCacheAndRateLimitIT.java).

#### HTTP End-to-End Latency Benchmark: MySQL Cache Miss vs. Redis Cache Hit (50,000 Rows, 200 Requests/Phase)
| Endpoint | MySQL Cache Miss (p50 / p95 / p99) | Redis Cache Hit (p50 / p95 / p99) | p95 Improvement |
| :--- | :--- | :--- | :--- |
| `GET /api/v1/expenses/summary?year=2026&month=12` | `33.12 ms` / `44.11 ms` / `57.25 ms` | `0.71 ms` / `1.08 ms` / `1.26 ms` | **~41x faster** (`97.6%` reduction) |
| `GET /api/v1/expenses/summary/categories?year=2026&month=12` | `37.73 ms` / `40.00 ms` / `42.63 ms` | `0.57 ms` / `0.80 ms` / `1.36 ms` | **~50x faster** (`98.0%` reduction) |

---

## Important Commands Run & Debugging Steps

### 1. Configure Java 21 in Terminal
```zsh
export JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
java -version
```

### 2. Install & Start Local MySQL 8.4 and Redis (Homebrew)
```zsh
# Install MySQL 8.4 LTS (matches Flyway) and Redis
brew install mysql@8.4 redis

# Start background services
brew services start mysql@8.4
brew services start redis

# One-time setup: create expense_tracker DB and expense_user account
/opt/homebrew/opt/mysql@8.4/bin/mysql -u root < src/main/resources/db/bootstrap/init-local-mysql.sql
```
*(Alternatively, if using Docker later: `docker compose up -d mysql redis` using [docker-compose.yml](docker-compose.yml).)*

### 3. Build, Test & Run the Application
```zsh
# Run tests and build executable JAR
mvn package

# Run the packaged application
java -jar target/expense-tracker-0.1.0-SNAPSHOT.jar
```

### 4. Debugging & Verification Commands
```zsh
# Check if MySQL (3306), Redis (6379), or Spring Boot (8080) are listening
lsof -iTCP -sTCP:LISTEN -P -n | grep -E '3306|6379|8080'

# Inspect Homebrew service status
brew services list

# Open MySQL CLI and verify Flyway-created tables
/opt/homebrew/opt/mysql@8.4/bin/mysql -u expense_user -pexpense_pass expense_tracker -e "SHOW TABLES;"

# Check Redis is responding
redis-cli ping

# Verify running endpoints
curl -i http://localhost:8080/actuator/health
curl -i http://localhost:8080/api/v1/system/ping
curl -i "http://localhost:8080/api/v1/system/ping?simulateError=true"
# Register & test JWT auth flow
curl -i -X POST http://localhost:8080/api/v1/auth/register \
  -H "Content-Type: application/json" \
  -d '{"fullName":"Aryan Asgar","email":"aryan@example.com","password":"StrongPassword123!"}'
# Swagger UI: http://localhost:8080/swagger-ui.html
```

---

## Configuration Reference (Localhost, MySQL, Redis & Docker)

All runtime settings live in [application.yml](src/main/resources/application.yml) and [application-dev.yml](src/main/resources/application-dev.yml), and can be overridden via environment variables (see [.env.example](.env.example)).

### 1. Application Server (`localhost:8080`)
| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `SERVER_PORT` | `8080` | HTTP port exposed by embedded Tomcat |
| `SPRING_PROFILES_ACTIVE` | `dev` | Active Spring profile (`dev` enables verbose SQL/Flyway logs) |
| `JWT_SECRET` | *(dev fallback)* | Base64 HS256 signing secret (must override in production) |

### 2. MySQL Database (`localhost:3306`)
| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `MYSQL_HOST` | `localhost` | MySQL hostname (`127.0.0.1` or RDS endpoint in prod) |
| `MYSQL_PORT` | `3306` | MySQL TCP port |
| `MYSQL_DATABASE` | `expense_tracker` | Database name (auto-created via `createDatabaseIfNotExist=true` if user has privileges) |
| `MYSQL_USER` | `expense_user` | DB username |
| `MYSQL_PASSWORD` | `expense_pass` | DB password |

- **Schema Migrations:** Flyway runs [V1__init_schema.sql](src/main/resources/db/migration/V1__init_schema.sql) and [V2__query_optimization_indexes.sql](src/main/resources/db/migration/V2__query_optimization_indexes.sql) automatically on startup (`ddl-auto: validate` verifies Hibernate entities match the SQL tables).
- **SQL GUI (`DBeaver Community` or `TablePlus`):**
  - Install: `brew install --cask dbeaver-community` (free all-in-one for MySQL/PostgreSQL/Oracle) or `brew install --cask tableplus` (clean Mac UI supporting MySQL + Redis)
  - **Type:** `MySQL` (`Standard TCP/IP`) | **Host:** `127.0.0.1` | **Port:** `3306`
  - **Username:** `expense_user` *(or `root` with empty password on local Homebrew)* | **Password:** `expense_pass` | **Database:** `expense_tracker`

### 3. Redis Cache & Token Store (`localhost:6379`)
| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `REDIS_HOST` | `localhost` | Redis hostname (`127.0.0.1` or ElastiCache endpoint in prod) |
| `REDIS_PORT` | `6379` | Redis TCP port |

- **Redis Insight / Another Redis Desktop Manager Setup:**
  - Install GUI: `brew install --cask redis-insight` (or `another-redis-desktop-manager`)
  - **Host:** `127.0.0.1` | **Port:** `6379` | **Username / Password:** *(leave blank)* | **Logical DB:** `0`

### 4. Docker vs. Homebrew vs. Production
- **Homebrew (`mysql@8.4`, `redis`):** Used only for **local Mac convenience** when Docker is not installed yet.
- **Docker Compose ([docker-compose.yml](docker-compose.yml)):** Installs via `brew install --cask orbstack` (lightweight Mac Docker runtime) or Docker Desktop. To switch from Homebrew to Docker anytime without changing Java code:
  ```zsh
  brew services stop mysql@8.4 redis
  docker compose up -d mysql redis
  ```
- **Production:** Never run local Homebrew services in prod. The containerized Java service reads `MYSQL_HOST`, `MYSQL_PASSWORD`, `REDIS_HOST`, and `JWT_SECRET` from environment/secrets managers pointing to managed **AWS RDS (MySQL)** and **AWS ElastiCache (Redis)**.
