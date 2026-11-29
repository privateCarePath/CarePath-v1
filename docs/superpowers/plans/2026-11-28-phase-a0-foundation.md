# Phase A0 — Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A bootable, CI-tested service that carries the legacy foundation over class-for-class. That foundation covers fail-fast secrets, four deny-by-default security chains with shared headers, tenant isolation, the legacy error shape and client-address resolution. A0 also makes four changes: the tenant aspect fails closed, a `TenantScope` handles nested save/restore, the limiter moves to Redis with HMAC account keys, and ShedLock is added.

**Architecture:** A single Maven module, base package **`com.carepath`**, with the same package layout and class names as the legacy repo (`config`, `domain`, `repository`, `security`, `tenant`, `web`, `web/dto`). Code is ported class-for-class with no renames. Postgres is migrated by Flyway and Redis backs the rate limiter. Integration tests run on Testcontainers.

**Tech Stack:** Java 21, Spring Boot **3.5.x** (upgraded from legacy 3.4.5), Spring Security 6, Spring Data JPA / Hibernate 6, AOP, Flyway, jjwt **0.12.x** (dependency only; wired in A2), spring-data-redis, Bucket4j (`bucket4j_jdk17-lettuce`), ShedLock (`shedlock-spring`, `shedlock-provider-jdbc-template`), Testcontainers, JUnit 5, AssertJ.

**Spec:** `docs/port/PORT-CHECKLIST.md` §1 (AUTH-R5), §2 (Tenant), §3 (Security), §11 (ADR-002), and `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (D2, D4, D5, D7, D8).

**Legacy source:** `privateCarePath/carePath` @ `7441f2b` (Spring Boot 3.4.5, package `com.carepath`). **Read the legacy class before porting it.** Keep its behaviour unless this plan names a change. If legacy contradicts the plan in a way not listed here, stop and ask.

## Global Constraints

- Java 21, Spring Boot 3.5.x, Postgres 16, Redis 7. jjwt stays on 0.12.x.
- Every HTTP path is under `/api/v1` (SEC-R3). Actuator is reached through `EndpointRequest`.
- **Error body (D7):** the legacy `web/dto/ErrorResponse` record, `{timestamp, status, error, message, code, fieldErrors}`, with `fieldErrors` a `Map<String,String>` present only on validation errors. A0 adds two rules on top of legacy:
  1. `code` is **always** set. Use the legacy codes: `VALIDATION_ERROR`, `UNKNOWN_FIELD`, `MALFORMED_REQUEST`, `MISSING_PARAMETER`, `INVALID_PARAMETER`, `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE`, `NOT_FOUND`, `FORBIDDEN`, `RATE_LIMITED`, `INTERNAL_ERROR`. A0 adds `UNAUTHORIZED` and `RATE_LIMIT_UNAVAILABLE`.
  2. `message` is a fixed server string and never contains submitted input.
  The code-only shape (`{"error":"<code>"}`) belongs to Track B phase B1, not here.
- **Required secrets (A0 list):** `JWT_SECRET`(32), `NATIONAL_ID_PEPPER`(16), `NATIONAL_ID_ENCRYPTION_KEY`(16), `DB_PASSWORD`(1), `MANAGEMENT_PASSWORD`(1), `REDIS_PASSWORD`(1), and **new** `RATE_LIMIT_KEY_SECRET`(32). `PLATFORM_ADMIN_PASSWORD` arrives with A1 and the conditional `TURNSTILE_SECRET_KEY` with A2. `ID_DOC_*` is out of Beta scope.
- **Tenant (D5):** legacy names and behaviour, except that `TenantFilterAspect` throws `TenantIsolationException` when no tenant is bound, instead of proceeding unscoped.
- **No plaintext national ID** in logs, errors or rate-limit keys. **Request DTOs only**, never entities, at the web edge. **Secrets come only from env.**
- Flyway from day one, one migration per phase (`V1__foundation.sql` here). Each table gets conditional `carepath_app` grants (D6).
- `mvn -B verify` is green before every commit. Conventional Commits.

## Review Focus

1. **A pooled thread reused after a handler threw** must see no tenant. This is `TenantFilterTest` (ported), which asserts the context is cleared in `finally`.
2. **A nested `TenantScope` inside a bound context** must restore the outer facility when it closes. This is the ADR-002 `clear()` gap, tested by `TenantScopeTest.nestedScopeRestoresOuter`.
3. **Redis down on a login bucket** fails closed with `503 RATE_LIMIT_UNAVAILABLE`, while other buckets fail open. This is `RedisRateLimiterIT.loginBucketFailsClosedWhenRedisDown`.
4. **Spoofed client IP:** a raw `X-Forwarded-For`, or a `CF-Connecting-IP` from a non-Cloudflare peer, must not change the rate-limit key (audit L1, AUTH-R5). This is covered by `ClientAddressResolverTest` (ported) and `RateLimitClientAddressTest` (ported).
5. **An error response on the ERROR dispatch** (e.g. a 404 from an unknown path that passes a chain) must keep its status and `ErrorResponse` body, not turn into a 403. This is `DenyByDefaultSecurityTest` (ported), plus `SecurityHeadersIT` checking that headers are present on error responses too.

---

## File Structure (all under `src/main/java/com/carepath/` unless noted)

```
pom.xml · docker-compose.dev.yml · .github/workflows/ci.yml
CarePathApplication.java
config/RequiredSecrets.java · config/MissingSecretException.java
config/RequiredSecretsEnvironmentPostProcessor.java      # A0 secret list
config/ProductionLoggingGuard.java
config/PersistenceConfig.java                            # repositoryBaseClass = TenantAwareJpaRepository
config/TenantConfig.java                                 # TenantFilter only (FacilityVerificationFilter → A1)
config/SchedulingConfig.java                             # NEW: ShedLock
domain/TenantScopedEntity.java · domain/package-info.java  # @FilterDef facilityFilter(facilityId)
repository/TenantScopedRepository.java · repository/TenantAwareJpaRepository.java
tenant/TenantContext.java · tenant/TenantFilter.java · tenant/TenantFilterAspect.java
tenant/TenantIsolationException.java · tenant/TenantScope.java   # TenantScope NEW
security/SecurityConfig.java                             # 4 chains + shared headers; JWT/etc. filters NOT wired yet
security/RestAuthenticationEntryPoint.java · security/RestAccessDeniedHandler.java
security/ClientAddressResolver.java
security/RateLimiter.java                                # now an INTERFACE
security/RedisRateLimiter.java · security/RateLimitKeys.java · security/RateLimitUnavailableException.java  # NEW
web/HealthController.java · web/GlobalExceptionHandler.java (generic handlers only) · web/LogSanitizer.java
web/dto/ErrorResponse.java
src/main/resources/application.yml · application-dev.yml · application-prod.yml
src/main/resources/META-INF/spring.factories
src/main/resources/db/migration/V1__foundation.sql
src/test/java/com/carepath/support/IntegrationTest.java  # Testcontainers base (Postgres 16 + Redis 7)
```

---

### Task 1: Skeleton + CI

**Files:**
- Create: `pom.xml` (port the legacy pom, minus out-of-scope deps: AWS S3, localstack; parent bumped to 3.5.x), `CarePathApplication.java`, `web/HealthController.java`, `application.yml`, `application-dev.yml`, `docker-compose.dev.yml`, `.github/workflows/ci.yml`, `support/IntegrationTest.java`
- Test: `web/HealthControllerTest.java` (ported, 1), `CarePathApplicationIT.contextLoads`

**Interfaces:**
- Produces: `GET /api/v1/health` (legacy body). `abstract class IntegrationTest`: `@SpringBootTest(webEnvironment=RANDOM_PORT)`, `@ActiveProfiles("test")`, static `PostgreSQLContainer("postgres:16-alpine")` and `GenericContainer("redis:7-alpine")` with a password, wired through `@DynamicPropertySource`. Every IT extends it. Surefire runs `*Test` and failsafe runs `*IT`, as in legacy.

- [ ] **Step 1:** Port `HealthControllerTest`, and write `CarePathApplicationIT.contextLoads`.
- [ ] **Step 2:** Run `mvn -B verify`. Expect a compilation failure.
- [ ] **Step 3:** Add the pom, application class, controller and config. The `test` profile supplies the A0 secrets with non-default values of valid length.
- [ ] **Step 4:** Run `mvn -B verify`. Expect a PASS.
- [ ] **Step 5:** Add the CI workflow (ubuntu-latest, Temurin 21, Maven cache, `mvn -B verify`).
- [ ] **Step 6:** Commit `chore: spring boot 3.5 skeleton, health endpoint, CI`.

### Task 2: Required secrets (SEC-R9)

**Files:**
- Create: `config/RequiredSecrets.java`, `config/MissingSecretException.java`, `config/RequiredSecretsEnvironmentPostProcessor.java`, and the `spring.factories` entry
- Test: `config/RequiredSecretsTest.java` (6), `config/RequiredSecretsEnvironmentPostProcessorTest.java` (10), both ported

**Interfaces:**
- Produces: the legacy API unchanged. `RequiredSecrets.validate(List<Secret>)`, `record Secret(String name, String value, int minLength)`, `KNOWN_DEV_DEFAULTS`, and an aggregated `MissingSecretException` that names secrets only. The post-processor builds the **A0 list** from Global Constraints.
  - `RATE_LIMIT_KEY_SECRET (carepath.security.rate-limit.key-secret)`, min 32.
  - Add `"dev-only-rate-limit-key-secret-change-me-0123456789"` to `KNOWN_DEV_DEFAULTS`.
  - Drop the `ID_DOC_*` and `PLATFORM_ADMIN_PASSWORD` entries and their dev defaults' *requirement*. The dev-default strings stay in the set.
  - Drop `TURNSTILE_SECRET_KEY` until A2.
  - Keep the legacy rule about which profiles skip validation.

- [ ] **Step 1:** Port both test classes. Adjust the expected list to the A0 list. Add `RequiredSecretsEnvironmentPostProcessorTest.rateLimitKeySecretIsRequired` (min 32, and the dev default is rejected).
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Port the classes.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: fail startup on missing or weak required secrets`.

### Task 3: V1 foundation migration

**Files:**
- Create: `db/migration/V1__foundation.sql`
- Test: `migration/V1FoundationIT.java`

**Interfaces:**
- Produces:
  - `facility`: the legacy final shape (checklist §5.4), with the `type` CHECK limited to `('CLINIC','HOSPITAL')`.
  - `platform_admin`: from checklist §1.4. `facility.verified_by` references it.
  - `shedlock(name varchar(64) PK, lock_until timestamptz NN, locked_at timestamptz NN, locked_by varchar(255) NN)`.
  - A `DO $$ … IF EXISTS (SELECT FROM pg_roles WHERE rolname='carepath_app') …` block that grants `SELECT, INSERT, UPDATE` on the three tables and `USAGE, SELECT` on their sequences. No `DELETE`.
  - Copy the column definitions from the legacy migrations (V1, V20, V30, V39), not from memory.

- [ ] **Step 1:** Write the tests. `facilityTypeRejectsLab`. `rejectedRequiresReason`. `appRoleHasNoDelete`, which creates the role in a container init script and asserts `has_table_privilege('carepath_app','facility','DELETE')` is false.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Write the migration.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: V1 foundation schema`.

### Task 4: Tenant (TEN-R1…R5, TEN-R7 fail-closed, ADR-002 clear())

**Files:**
- Create: `tenant/TenantContext.java`, `tenant/TenantFilter.java`, `tenant/TenantFilterAspect.java`, `tenant/TenantIsolationException.java`, `domain/TenantScopedEntity.java`, `domain/package-info.java`, `repository/TenantScopedRepository.java`, `repository/TenantAwareJpaRepository.java`, `config/PersistenceConfig.java`, `config/TenantConfig.java`, **new** `tenant/TenantScope.java`
- Test: these are all ported: `tenant/TenantContextTest` (3), `tenant/TenantFilterTest` (4), `config/FilterOrderTest` (1), `tenant/TenantIsolationIT` (4, on `TenantIsolationTestBase`). These are new: `tenant/TenantScopeTest`, `tenant/TenantFailClosedIT`. Tests use a test-only tenant entity and repository under `src/test`, because the legacy base uses real entities that don't exist yet. Keep the 4 test bodies.

**Interfaces:**
- Produces, with the legacy behaviour kept:
  - `TenantContext.set(Long)` rejects null. Also `get()`, `isSet()` and `clear()`.
  - `TenantIsolationException`.
  - The Hibernate filter `facilityFilter` with parameter `facilityId` (constants on `TenantScopedEntity`).
  - `TenantScopedEntity` keeps both `@PrePersist` (stamp from context) and `@PreUpdate` (the cross-facility guard).
  - `TenantScopedRepository` and `TenantAwareJpaRepository`, which closes the `findById`/`existsById` hole. `PersistenceConfig` wires it with `@EnableJpaRepositories(basePackages="com.carepath.repository", repositoryBaseClass=TenantAwareJpaRepository.class)`. The test repository package must be covered too, so add `"com.carepath"` test scanning through a test config.
  - `TenantFilterAspect` keeps `@Around("this(com.carepath.repository.TenantScopedRepository)")` and the `TransactionTemplate` wrapping.
  - `TenantFilter` is registered at order −99 in `TenantConfig`. The `FacilityVerificationFilter` registration is **left out** until A1.
- **Change (D5):** `TenantFilterAspect.enableTenantFilter` throws `new TenantIsolationException("No tenant bound for " + <repository method>)` when `TenantContext.get() == null`.
- **New:** `public final class TenantScope implements AutoCloseable`, with `static TenantScope bind(Long facilityId)`, which saves `TenantContext.get()` and then calls `set`. `close()` restores the saved value, or calls `clear()` if there was none. Rule for every later phase: code that binds a tenant outside `TenantFilter` (`acceptInvite`, `refreshStaff`, provisioning/seeding) must use `try (var s = TenantScope.bind(id))`.

- [ ] **Step 1:** Port `TenantContextTest`, `TenantFilterTest` and `FilterOrderTest`. In `TenantFilterTest`, **rewrite** `noAuthenticationProceedsUnscoped` as `noAuthenticationBindsNoTenant`: the filter still binds nothing, and the test asserts `TenantContext.isSet()` is false inside the chain. Move the "a scoped query must now throw" assertion to `TenantFailClosedIT`.
- [ ] **Step 2:** Write `TenantScopeTest`, with three cases. `nestedScopeRestoresOuter`: bind 1, then bind 2, close the inner one, and assert `get()==1L`. `outermostCloseClears`. `closeRestoresEvenWhenBodyThrows`.
- [ ] **Step 3:** Port `TenantIsolationIT` and `TenantIsolationTestBase`, with 4 tests: own rows only, `findById` never another facility's row, a spoofed `facility_id` is overridden, and the update guard. Write `TenantFailClosedIT` with three cases. `scopedQueryWithoutTenantThrows` calls `findAll()` with no tenant and expects `TenantIsolationException`. `findByIdWithoutTenantThrows`. `scopedQueryInsideTenantScopeWorks`.
- [ ] **Step 4:** Run the tests. Expect them to FAIL.
- [ ] **Step 5:** Port the classes, then apply the D5 change and add `TenantScope`.
- [ ] **Step 6:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 7:** Commit `feat: tenant isolation (fail-closed) and TenantScope save/restore`.

### Task 5: Security chains + headers (SEC-R1…R3, SEC-R8 headers)

**Files:**
- Create: `security/SecurityConfig.java`, `security/RestAuthenticationEntryPoint.java`, `security/RestAccessDeniedHandler.java`
- Test: these are ported: `security/DenyByDefaultSecurityTest` (11), `security/AuthorizationCoverageTest` (5), `web/SecurityHeadersIT` (2)

**Interfaces:**
- Produces the legacy order and matchers:
  - `@Order(0)` actuator: `securityMatcher(EndpointRequest.toAnyEndpoint())`, HTTP Basic, `health` public, everything else `ROLE_ACTUATOR`.
  - `@Order(1)` portal: `/api/v1/portal/**`.
  - `@Order(2)` platform: `/api/v1/platform/**`.
  - `@Order(3)` staff: everything else.
  - Every chain: `dispatcherTypeMatchers(ERROR, ASYNC).permitAll()` first, the chain's own public allowlist next, and `anyRequest().denyAll()` last. Every chain is stateless with CSRF off.
  - The shared legacy headers: HSTS, CSP, frame options, referrer policy, and strict-origin CORS from config with no wildcard, where an empty list means no origin.
  - `RestAuthenticationEntryPoint` returns 401 and `RestAccessDeniedHandler` returns 403. Both write `ErrorResponse`, with code `UNAUTHORIZED` and `FORBIDDEN`.
  - Keep the public allowlists to the A0 endpoints only (health). Leave the legacy allowlist structure in place, ready for A2.
  - **Not wired in A0:** the JWT, session-revalidation, rate-limit and Turnstile filters, all in A2. Don't add a `PublicEndpoints` class unless `AuthorizationCoverageTest` needs one single source. If it does, use the legacy structure.

- [ ] **Step 1:** Port the three test classes. Cases that need endpoints arriving in later phases are cut to the A0 surface. List each cut case in the commit body, with the phase that restores it.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Port `SecurityConfig` (chains and headers only), plus the entry point and the handler.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: deny-by-default security chains, shared headers, REST auth handlers`.

### Task 6: Error handler (SEC-R10, SEC-R12, SEC-R13)

**Files:**
- Create: `web/dto/ErrorResponse.java`, `web/GlobalExceptionHandler.java` (generic handlers only), `web/LogSanitizer.java`, `config/ProductionLoggingGuard.java`. Set `spring.jackson.deserialization.fail-on-unknown-properties: true`.
- Test: these are ported: `web/ValidationErrorShapeTest` (5), `web/ValidationFailureLeakIT` (1), `web/dto/UnknownFieldRejectionTest` (9, against test-only DTOs), `config/ProductionLoggingGuardTest` (7). These are new: `web/ErrorResponseInvariantsTest`.

**Interfaces:**
- Produces:
  - The legacy `ErrorResponse` record and its factories.
  - The legacy generic handlers: validation → `VALIDATION_ERROR`, unknown property → `UNKNOWN_FIELD`, unreadable body → `MALFORMED_REQUEST`, missing parameter, type mismatch → `INVALID_PARAMETER`, method not allowed, unsupported media type, no handler → `NOT_FOUND`, access denied → `FORBIDDEN`, `TenantIsolationException` and anything else → 500 `INTERNAL_ERROR`, and `RateLimitUnavailableException` → 503 `RATE_LIMIT_UNAVAILABLE`.
  - Domain handlers (PATIENT_*, VISIT_*, …) port with their phases.
- **Tightenings (D7):** every handler uses a `withCode` factory, so `code` is never null. Every `message` is a constant string. Audit every legacy handler that builds a message from `ex.getMessage()` or from a field value, and replace it.

- [ ] **Step 1:** Port the four test classes. Write `ErrorResponseInvariantsTest`, which drives every generic handler with a request carrying the marker `29001011234567`. It has two cases. `codeIsAlwaysSet` asserts `code` is non-null for every handler. `messageNeverEchoesInput` asserts the body contains no marker and the captured log line contains no marker.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Port and tighten.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: legacy error shape with mandatory code and fixed messages`.

### Task 7: Redis limiter + ClientAddressResolver (AUTH-R5, ADR-002 in-memory limiter)

**Files:**
- Create: `security/ClientAddressResolver.java` (ported), `security/RateLimiter.java` (now an interface), `security/RedisRateLimiter.java`, `security/RateLimitKeys.java`, `security/RateLimitUnavailableException.java`
- Test: these are ported: `security/ClientAddressResolverTest` (5), `security/RateLimitClientAddressTest` (2), `security/RateLimiterTest` (3, re-pointed at the Redis implementation). These are new: `security/RateLimitKeysTest`, `security/RedisRateLimiterIT`.

**Interfaces:**
- Produces:
  - `ClientAddressResolver`, unchanged from legacy. It trusts `CF-Connecting-IP` only when the peer is inside the configured Cloudflare ranges, and never reads raw `X-Forwarded-For`.
  - `public interface RateLimiter { boolean tryConsume(String key); }`. This is the legacy call shape, so the A2 `RateLimitFilter` ports unchanged.
  - `RedisRateLimiter implements RateLimiter`, built with `(LettuceBasedProxyManager<String> proxy, String bucketName, int capacity, Duration window, FailMode failMode)`, where `enum FailMode { OPEN, CLOSED }`. Its Redis key is `rl:<bucketName>:<key>`. On a Redis connection failure, `CLOSED` throws `RateLimitUnavailableException` and `OPEN` returns true.
  - `RateLimitKeys.account(String realm, String normalizedIdentifier)` returns the lowercase hex of HMAC-SHA256(`RATE_LIMIT_KEY_SECRET`, `realm + ":" + identifier`). It's used for all three realms, `STAFF`, `PATIENT` and `PLATFORM`.
  - `RateLimitKeys.ip(HttpServletRequest)` returns `ClientAddressResolver.resolve(request)`.
  - No national ID is ever a key.
  - Login buckets are built `CLOSED` and the rest `OPEN`. Wiring the full `RateLimitFilter` bucket table is A2.

- [ ] **Step 1:** Port `ClientAddressResolverTest`, `RateLimitClientAddressTest` and `RateLimiterTest` (capacity, window reset, separate keys) against `RedisRateLimiter` on Testcontainers Redis. If `RateLimiterTest` needs the real container, rename it to `RateLimiterIT`.
- [ ] **Step 2:** Write `RateLimitKeysTest`, with four cases. `accountKeyIsNotPlaintext`. `sameInputSameKey`. `realmsDoNotCollide`. `differentSecretDifferentKey`.
- [ ] **Step 3:** Write `RedisRateLimiterIT`, with three cases. `limitIsSharedAcrossTwoInstances`: two limiters on the same Redis with capacity 5, three consumes on each, and the sixth is false. `loginBucketFailsClosedWhenRedisDown`: on a dedicated container that gets stopped, `CLOSED` throws and `OPEN` returns true. `unavailableMapsTo503`: `RATE_LIMIT_UNAVAILABLE` comes back through `GlobalExceptionHandler`.
- [ ] **Step 4:** Run the tests. Expect them to FAIL.
- [ ] **Step 5:** Implement.
- [ ] **Step 6:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 7:** Commit `feat: redis rate limiter with HMAC account keys; port ClientAddressResolver`.

### Task 8: ShedLock (ADR-002 ShedLock gap)

**Files:**
- Create: `config/SchedulingConfig.java`
- Test: `config/ShedLockIT.java`, `architecture/ArchitectureTest.java`

**Interfaces:**
- Produces:
  - `@EnableScheduling @EnableSchedulerLock(defaultLockAtMostFor="PT10M")`, plus a `JdbcTemplateLockProvider` using `.usingDbTime()` on `shedlock`.
  - The rule: every `@Scheduled` method also carries `@SchedulerLock(name="<SimpleClassName>.<method>")`.
  - Legacy has no locks. These jobs get them when they port: `CredentialCleanupService` (A10), `IdempotencyCleanupService` (A5, if kept). `IdDocumentRetentionService` is out of scope.

- [ ] **Step 1:** Write `ShedLockIT.onlyOneOfTwoConcurrentRunsExecutes`, where two threads hold two `DefaultLockingTaskExecutor`s and an `AtomicInteger` ends at 1. Write `ArchitectureTest.everyScheduledMethodHasSchedulerLock`, a reflection scan of `com.carepath`.
- [ ] **Step 2:** Run the tests. Expect `ShedLockIT` to FAIL because there's no `LockProvider` yet. `ArchitectureTest` passes, since there are no scheduled methods yet.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: shedlock for scheduled jobs`.

---

## Done criteria for A0

- CI (`mvn -B verify`) is green.
- These are ticked in `PORT-CHECKLIST.md`:
  - TEN-R1…R5, and TEN-R7 as fail-closed.
  - SEC-R1…R3, SEC-R9, SEC-R10, SEC-R12, SEC-R13.
  - AUTH-R5.
  - The ADR-002 rows for the in-memory limiter, `TenantContext.clear()` and ShedLock.
- These are deferred:
  - SEC-R4…R7 and the rest of SEC-R8 (JWT and session): A2.
  - SEC-R11 PHI log masking: A4.
  - SEC-R14 and SEC-R15: A11.
  - TEN-R6, R8 and R9 (`FacilityVerificationFilter` and `FacilityVerificationGateIT`, 13 tests): A1.
