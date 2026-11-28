# Phase A0 — Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A bootable, CI-tested Spring Boot service with the guarantees every later phase relies on. It fails fast on missing secrets, denies by default across four security chains, isolates tenants and fails closed when none is set, returns one uniform error shape, rate-limits through Redis, and runs scheduled jobs under ShedLock.

**Architecture:** This is a single Maven module, `carepath-api`, with base package `eg.carepath`. Packages split by responsibility (`config`, `security`, `tenant`, `ratelimit`, `web`) and each later area adds its own package. Postgres is migrated by Flyway. Redis backs the rate limiter. Integration tests run on Testcontainers (Postgres 16 and Redis 7).

**Tech Stack:** Java 21, Spring Boot 3.5.x (latest patch), Spring Security 6, Spring Data JPA / Hibernate 6, Flyway, Bucket4j (`bucket4j_jdk17-lettuce`), ShedLock (`shedlock-provider-jdbc-template`), Testcontainers, JUnit 5, AssertJ.

**Spec:** `docs/port/PORT-CHECKLIST.md` §2 (Tenant), §3 (Security), §11 (ADR-002), and `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (decisions D2, D4, D5, D6).

**Legacy source:** `privateCarePath/carePath` @ `7441f2b`. Attach it with `add_repo` (read access). When a task says "port X", read the legacy class first and keep its behaviour unless this plan says otherwise.

## Global Constraints

- Java 21; Spring Boot 3.5.x; Postgres 16; Redis 7.
- Every HTTP path under `/api/v1` (SEC-R3).
- Required secrets: `JWT_SECRET`, `NATIONAL_ID_PEPPER`, `NATIONAL_ID_ENCRYPTION_KEY`, `RATE_LIMIT_KEY_SECRET`. Missing or blank means startup fails (SEC-R9).
- Error body shape: `{"error":"<CODE>","fields":[{"field":"<name>","code":"<CODE>"}]}`, with `fields` present only on validation errors. Never echo the submitted value (SEC-R12).
- Unknown JSON fields → `400 {"error":"UNKNOWN_FIELD"}` (SEC-R13).
- Rate-limit rejection → `429 {"error":"RATE_LIMITED","retry_after":<seconds>}`.
- Tenant: no tenant bound means a scoped repository throws `TenantNotBoundException`. It never runs the query unscoped (D5).
- Flyway: one file per phase. This phase is `V1__foundation.sql`. Every table gets `GRANT SELECT, INSERT[, UPDATE] … TO carepath_app` when the role exists (D6).
- Commit messages are Conventional Commits (`feat:`, `test:`, `chore:`).

## Review Focus

1. **The `TenantContext` is still bound to a pooled thread after a request whose handler threw.** The next request on that thread must see no tenant. This is covered in Task 4 (`TenantFilterTest.clearsContextWhenHandlerThrows`).
2. **A nested `TenantScope` inside an already-bound context**, as in `acceptInvite`/`refreshStaff` (ADR-002 gap). Closing the inner scope must restore the outer facility, not clear it. This is covered in Task 4 (`TenantScopeTest.nestedScopeRestoresOuter`).
3. **Redis is down when a rate-limited request arrives.** Decide whether this fails open or closed. Login endpoints fail **closed** (`503 RATE_LIMIT_UNAVAILABLE`), because an open limiter on login invites brute force. This is covered in Task 7 (`RedisRateLimiterIT.loginBucketFailsClosedWhenRedisDown`).
4. **An unknown path or method**, e.g. `GET /api/v1/nope` or `DELETE /api/v1/health`, must get `401`/`403`, never `404` (which leaks routing) or `200`. This is covered in Task 5 (`DenyByDefaultSecurityTest.unknownPathIsDenied`).
5. **A validation error on a field holding a national ID** must not echo the value in the body or the log. This is covered in Task 6 (`ValidationErrorShapeTest.doesNotEchoRejectedValue`).

---

## File Structure

```
pom.xml
docker-compose.dev.yml                      # postgres:16, redis:7
.github/workflows/ci.yml                    # mvn -B verify
src/main/java/eg/carepath/
  CarePathApplication.java
  config/RequiredSecrets.java               # list + validation
  config/RequiredSecretsEnvironmentPostProcessor.java
  config/ProductionLoggingGuard.java
  config/SchedulingConfig.java              # ShedLock
  security/SecurityConfig.java              # 4 chains
  security/PublicEndpoints.java             # allowlist (single source)
  tenant/TenantContext.java
  tenant/TenantScope.java                   # AutoCloseable save/restore
  tenant/TenantFilter.java
  tenant/TenantScopedEntity.java            # @MappedSuperclass, @Filter
  tenant/TenantFilterAspect.java
  tenant/TenantNotBoundException.java
  ratelimit/RateLimiter.java                # interface
  ratelimit/RedisRateLimiter.java
  ratelimit/RateLimitKeys.java              # HMAC key derivation
  ratelimit/RateLimitUnavailableException.java
  web/HealthController.java
  web/error/ApiError.java                   # record
  web/error/GlobalExceptionHandler.java
src/main/resources/
  application.yml · application-prod.yml
  META-INF/spring.factories                 # registers the post-processor
  db/migration/V1__foundation.sql
src/test/java/eg/carepath/...               # mirrors main
src/test/java/eg/carepath/support/IntegrationTest.java   # Testcontainers base
```

---

### Task 1: Skeleton, health endpoint, CI

**Files:**
- Create: `pom.xml`, `CarePathApplication.java`, `web/HealthController.java`, `application.yml`, `docker-compose.dev.yml`, `.github/workflows/ci.yml`, `support/IntegrationTest.java`
- Test: `web/HealthControllerTest.java`, `CarePathApplicationIT.java`

**Interfaces:**
- Produces: `GET /api/v1/health` → `200 {"status":"UP"}`. `abstract class IntegrationTest` (`@SpringBootTest(webEnvironment=RANDOM_PORT)`, static `PostgreSQLContainer<?>("postgres:16-alpine")` and `GenericContainer<?>("redis:7-alpine")` wired by `@DynamicPropertySource`). Every later IT extends it.

- [ ] **Step 1:** Write `HealthControllerTest.returnsUp` (`@WebMvcTest`): asserts `status().isOk()` and `jsonPath("$.status").value("UP")`.
- [ ] **Step 2:** Run `mvn -q test -Dtest=HealthControllerTest`. Expect it to fail on compilation.
- [ ] **Step 3:** Create `pom.xml` (parent `spring-boot-starter-parent` 3.5.x; `<java.version>21`; starters web, security, data-jpa, validation, data-redis, actuator; flyway-core + flyway-database-postgresql; postgresql; bucket4j_jdk17-lettuce; shedlock-spring + shedlock-provider-jdbc-template; test: spring-boot-starter-test, spring-security-test, testcontainers postgresql + junit-jupiter). Configure surefire for `*Test` and failsafe for `*IT`. Then add `HealthController`.
- [ ] **Step 4:** Write `CarePathApplicationIT.contextLoads` extending `IntegrationTest`.
- [ ] **Step 5:** Run `mvn -B verify`. Expect both tests to pass.
- [ ] **Step 6:** Add `ci.yml` (ubuntu-latest, temurin 21, `mvn -B verify`) and `docker-compose.dev.yml`.
- [ ] **Step 7:** Commit `chore: spring boot skeleton, health endpoint, CI`.

### Task 2: Required secrets fail fast (SEC-R9)

**Files:**
- Create: `config/RequiredSecrets.java`, `config/RequiredSecretsEnvironmentPostProcessor.java`, `META-INF/spring.factories`
- Test: `config/RequiredSecretsTest.java`, `config/RequiredSecretsEnvironmentPostProcessorTest.java`

**Interfaces:**
- Produces: `RequiredSecrets.NAMES : List<String>` (the four names in Global Constraints). `static void RequiredSecrets.validate(Function<String,String> lookup)` throws `MissingSecretsException(List<String> missing)`. The message lists the **names** only, never the values. Port from legacy `RequiredSecrets` (6 + 10 tests).

- [ ] **Step 1:** Port the legacy tests and add `RequiredSecretsTest.blankCountsAsMissing` and `messageNeverContainsAValue`. The second test sets `JWT_SECRET=s3cr3t` with the others missing, then asserts the message does not contain `s3cr3t`.
- [ ] **Step 2:** Run the tests. Expect them to fail.
- [ ] **Step 3:** Implement, and register the post-processor in `spring.factories`. Test profiles supply dummy values through `src/test/resources/application-test.yml`.
- [ ] **Step 4:** Run the tests. Expect them to pass.
- [ ] **Step 5:** Commit `feat: fail startup on missing required secrets`.

### Task 3: Flyway V1 foundation schema

**Files:**
- Create: `db/migration/V1__foundation.sql`
- Test: `migration/V1FoundationIT.java`

**Interfaces:**
- Produces these tables. Later phases add their own FKs to `facility(id)`.
  - `facility`: copy the checklist §5.4 definition. **Drop** `LAB`/`RADIOLOGY_CENTER` from the `type` CHECK, keeping (`'CLINIC','HOSPITAL'`).
  - `platform_admin`: copy the checklist §1.4 definition.
  - `shedlock(name varchar(64) PK, lock_until timestamptz NN, locked_at timestamptz NN, locked_by varchar(255) NN)`.
  - A `DO $$ … IF EXISTS (SELECT FROM pg_roles WHERE rolname='carepath_app') THEN GRANT … END IF $$` block. It grants `SELECT, INSERT, UPDATE` on all three tables and `USAGE` on their sequences, with no `DELETE`.

- [ ] **Step 1:** Write `V1FoundationIT`. `facilityTypeRejectsLab` asserts that inserting `type='LAB'` throws `DataIntegrityViolationException`. `rejectedRequiresReason` asserts that `verification_status='REJECTED'` with a null `rejection_reason` throws. `appRoleHasNoDelete` creates the role first in an `@BeforeAll` init script, then asserts `has_table_privilege('carepath_app','facility','DELETE')` is false.
- [ ] **Step 2:** Run `mvn -B verify -Dit.test=V1FoundationIT`. Expect it to fail.
- [ ] **Step 3:** Write the migration.
- [ ] **Step 4:** Run the test. Expect it to pass.
- [ ] **Step 5:** Commit `feat: V1 foundation schema`.

### Task 4: Tenant context, scope, filter, fail-closed aspect (TEN-R1…R5, R7, ADR-002 clear())

**Files:**
- Create: everything under `tenant/`
- Test: `tenant/TenantContextTest.java`, `tenant/TenantScopeTest.java`, `tenant/TenantFilterTest.java`, `tenant/TenantIsolationIT.java` (with a test-only entity `TestNote extends TenantScopedEntity` and its repository, under `src/test`)

**Interfaces:**
- Produces:
  - `TenantContext`: `static Optional<Long> current()`, `static long require()` (throws `TenantNotBoundException`), package-private `set(long)` / `clear()`. `set` takes a primitive, so `set(null)` can't compile (TEN-R2).
  - `TenantScope implements AutoCloseable`: `static TenantScope bind(long facilityId)`. `close()` restores the previous value, or clears it if there was none. Later code uses only `try (var s = TenantScope.bind(id)) { … }`, never `set`/`clear` directly.
  - `TenantFilter extends OncePerRequestFilter`: binds from the staff JWT claim `fid`, clears in `finally`, and skips `/api/v1/portal/**` and `/api/v1/platform/**` (TEN-R6). Until the auth phase adds the JWT filter, it reads the facility id from the `Authentication` details through the interface `FacilityPrincipal { long facilityId(); }`.
  - `TenantScopedEntity`: `@MappedSuperclass`, `facility_id` column, `@FilterDef(name="tenant", parameters=@ParamDef(name="fid", type=Long.class))`, `@Filter(name="tenant", condition="facility_id = :fid")`. `@PrePersist` overwrites `facilityId` with `TenantContext.require()` (TEN-R5).
  - `TenantFilterAspect`: `@Around` every `TenantScopedRepository` method. It enables the `tenant` filter with `TenantContext.require()`. **There is no unscoped path** (D5).
  - `interface TenantScopedRepository<T, ID> extends JpaRepository<T, ID>`, with `findById` overridden to a filtered JPQL query so the by-ID hole is closed (TEN-R4).

- [ ] **Step 1:** Write the unit tests: `TenantContextTest.requireThrowsWhenUnbound`, `TenantScopeTest.nestedScopeRestoresOuter` (bind 1, bind 2, close inner → `current()==Optional.of(1L)`), `TenantScopeTest.outermostCloseClears`, `TenantFilterTest.clearsContextWhenHandlerThrows`, `TenantFilterTest.skipsPortalAndPlatform`.
- [ ] **Step 2:** Write the IT, `TenantIsolationIT`. `findByIdOfOtherFacilityIsEmpty` saves a note under facility A and reads it under B, expecting empty. `spoofedFacilityIdIsOverwritten` sets `facilityId=B` while bound to A and expects the stored value to be A. `queryWithoutTenantThrows` calls `findAll()` unbound and expects `TenantNotBoundException`.
- [ ] **Step 3:** Run the tests. Expect them to fail.
- [ ] **Step 4:** Implement.
- [ ] **Step 5:** Run the tests. Expect them to pass.
- [ ] **Step 6:** Commit `feat: tenant isolation, fail-closed, scope save/restore`.

### Task 5: Four deny-by-default security chains + authorization coverage (SEC-R1…R3)

**Files:**
- Create: `security/SecurityConfig.java`, `security/PublicEndpoints.java`
- Test: `security/DenyByDefaultSecurityTest.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Produces:
  - Chains, matched by `securityMatcher` and ordered: `@Order(1)` actuator (`/actuator/**`, HTTP Basic, `ROLE_ACTUATOR`, `health` public). `@Order(2)` portal (`/api/v1/portal/**`). `@Order(3)` platform (`/api/v1/platform/**`). `@Order(4)` staff (`/api/v1/**`). Each chain ends in `anyRequest().denyAll()`, and each is stateless with CSRF off. JWT authentication is a placeholder until phase A2: no token means `401`.
  - `PublicEndpoints.ALL : Set<PublicEndpoint>`, where `record PublicEndpoint(HttpMethod method, String pattern)`. Each chain permits only its own entries. For now the set holds only `GET /api/v1/health`.
  - `@EnableMethodSecurity`.

- [ ] **Step 1:** Port `DenyByDefaultSecurityTest` (11 tests) and add `unknownPathIsDenied` (`GET /api/v1/nope` → 401) and `wrongMethodOnPublicIsDenied` (`DELETE /api/v1/health` → 401/403).
- [ ] **Step 2:** Port `AuthorizationCoverageTest`. It scans every `RequestMappingInfo` through `RequestMappingHandlerMapping` and asserts the following. `everyEndpointIsAuthorizedOrExplicitlyPublic`, `noEndpointIsBothAnnotatedAndPublic`, `publicAllowlistHasNoStaleEntries`, `everyEndpointIsVersioned` (path starts with `/api/v1/` or is under `/actuator`).
- [ ] **Step 3:** Run the tests. Expect them to fail.
- [ ] **Step 4:** Implement.
- [ ] **Step 5:** Run the tests. Expect them to pass.
- [ ] **Step 6:** Commit `feat: deny-by-default security chains and authz coverage test`.

### Task 6: Uniform error shape, no echo, unknown-field rejection, logging guard (SEC-R10, R12, R13)

**Files:**
- Create: `web/error/ApiError.java`, `web/error/GlobalExceptionHandler.java`, `config/ProductionLoggingGuard.java`. Set `spring.jackson.deserialization.fail-on-unknown-properties: true` in `application.yml`.
- Test: `web/ValidationErrorShapeTest.java`, `web/UnknownFieldRejectionTest.java`, `config/ProductionLoggingGuardTest.java`

**Interfaces:**
- Produces: `record ApiError(String error, List<FieldError> fields, Integer retryAfter)`, where `record FieldError(String field, String code)`. It serializes with `@JsonInclude(NON_NULL)`, and `retryAfter` serializes as `retry_after`. The handler maps:
  - `MethodArgumentNotValidException` → 400 `VALIDATION_FAILED`, with each field's code taken from the constraint annotation's simple name upper-snake (`NotBlank` → `NOT_BLANK`).
  - `UnrecognizedPropertyException` → 400 `UNKNOWN_FIELD`.
  - `TenantNotBoundException` → 500 `INTERNAL`, logged at ERROR.
  - `RateLimitedException` → 429 `RATE_LIMITED`.
  - `RateLimitUnavailableException` → 503 `RATE_LIMIT_UNAVAILABLE`.
  - Anything else → 500 `INTERNAL`, with no message and no stack trace in the body.
- `ProductionLoggingGuard` is an `ApplicationListener<ApplicationReadyEvent>` active under profile `prod`. It throws if any logger under `eg.carepath` is at DEBUG or TRACE.

- [ ] **Step 1:** Write the tests. `ValidationErrorShapeTest.doesNotEchoRejectedValue` posts `{"nationalId":"29001011234567"}` to a test-only controller with `@Pattern` failing, and asserts the response body does not contain `29001011234567`. `fieldCodesAreUpperSnake`. Port `UnknownFieldRejectionTest` (9) against a test-only DTO. Port `ProductionLoggingGuardTest` (7).
- [ ] **Step 2:** Run the tests. Expect them to fail.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests. Expect them to pass.
- [ ] **Step 5:** Commit `feat: uniform error shape, unknown-field rejection, prod logging guard`.

### Task 7: Redis rate limiter with HMAC keys (AUTH-R1 groundwork, AUTH-R4, ADR-002 in-memory gap)

**Files:**
- Create: `ratelimit/RateLimiter.java`, `ratelimit/RedisRateLimiter.java`, `ratelimit/RateLimitKeys.java`, `ratelimit/RateLimitedException.java`, `ratelimit/RateLimitUnavailableException.java`
- Test: `ratelimit/RateLimitKeysTest.java`, `ratelimit/RedisRateLimiterIT.java`

**Interfaces:**
- Produces:
  - `interface RateLimiter { Decision tryConsume(String bucket, String key, Limit limit); }`, where `record Limit(long capacity, Duration window, FailMode failMode)`, `enum FailMode { OPEN, CLOSED }`, and `record Decision(boolean allowed, long retryAfterSeconds)`.
  - `RedisRateLimiter` uses Bucket4j `LettuceBasedProxyManager`, with the Redis key `rl:<bucket>:<key>`. On a Redis connection failure, `OPEN` returns allowed and `CLOSED` throws `RateLimitUnavailableException`.
  - `RateLimitKeys.account(String realm, String normalizedIdentifier) : String` returns the lowercase hex of HMAC-SHA256(`RATE_LIMIT_KEY_SECRET`, realm + ":" + identifier). `RateLimitKeys.ip(String clientIp) : String` returns the IP as-is. Phase A2 wires the login limits (IP 60/min and account 5/min, both `CLOSED`) onto this. No national ID is ever a key (AUTH-R4).

- [ ] **Step 1:** Write `RateLimitKeysTest`. `accountKeyIsNotPlaintext` asserts the key does not contain the email. `sameInputSameKey`. `realmsDoNotCollide` asserts `account("STAFF",x) != account("PATIENT",x)`.
- [ ] **Step 2:** Write `RedisRateLimiterIT`. `sixthAttemptWithinWindowIsRejected` uses capacity 5 per minute and asserts that `retryAfterSeconds` is between 1 and 60. `limitIsSharedAcrossTwoInstances` builds two `RedisRateLimiter` beans on the same Redis; three consumes on each with capacity 5 must reject the sixth. `loginBucketFailsClosedWhenRedisDown` stops the container, then `CLOSED` throws `RateLimitUnavailableException` and `OPEN` returns allowed. Use a dedicated container per test class for this case.
- [ ] **Step 3:** Run the tests. Expect them to fail.
- [ ] **Step 4:** Implement.
- [ ] **Step 5:** Run the tests. Expect them to pass.
- [ ] **Step 6:** Commit `feat: redis-backed rate limiter with HMAC account keys`.

### Task 8: ShedLock for scheduled jobs (ADR-002 ShedLock gap)

**Files:**
- Create: `config/SchedulingConfig.java`
- Test: `config/ShedLockIT.java`

**Interfaces:**
- Produces: `@EnableScheduling @EnableSchedulerLock(defaultLockAtMostFor="PT10M")`, and a `LockProvider` bean using `JdbcTemplateLockProvider` with `.usingDbTime()` on the `shedlock` table from Task 3. Rule for later phases: every `@Scheduled` method also carries `@SchedulerLock(name="<ClassName>.<method>")`.

- [ ] **Step 1:** Write `ShedLockIT.onlyOneOfTwoConcurrentRunsExecutes`. It runs a test-only `@SchedulerLock` method concurrently from two threads, each holding its own `LockingTaskExecutor`, and asserts an `AtomicInteger` equals 1.
- [ ] **Step 2:** Add `ArchitectureTest.everyScheduledMethodHasSchedulerLock`, a reflection scan of `eg.carepath` that guards later phases.
- [ ] **Step 3:** Run the tests. Expect `ShedLockIT` to fail with no `LockProvider` bean, and `ArchitectureTest` to pass, since there are zero scheduled methods yet.
- [ ] **Step 4:** Implement.
- [ ] **Step 5:** Run the tests. Expect them to pass.
- [ ] **Step 6:** Commit `feat: shedlock for scheduled jobs`.

---

## Done criteria for A0

- `mvn -B verify` is green in CI.
- In `PORT-CHECKLIST.md`, tick TEN-R1…R5, TEN-R7 (as fail-closed), SEC-R1…R3, SEC-R9, SEC-R10, SEC-R12, SEC-R13. Also tick these ADR-002 rows: in-memory limiter, `TenantContext.clear()`, ShedLock.
- Deferred to later phases: SEC-R4…R6 (need JWT, phase A2), SEC-R7/R8 (with A2), SEC-R11 PHI masking (A4), SEC-R14/R15 (A9), TEN-R6/R8/R9 (A1/A7).
