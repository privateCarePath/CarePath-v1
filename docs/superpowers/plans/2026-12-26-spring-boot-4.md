# Spring Boot 4.2: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move CarePath from Spring Boot 3.5.16 to 4.2.1 without anyone noticing.

**Architecture:** First tests that pin today's behaviour, green on 3.5. Then the version change, where those tests show what broke, and the fixes. Then the clean-up that the new version allows, and the proof on the real Docker setup. One pull request.

**Tech Stack:** Java 21, Spring Boot 4.2.1 (Spring 7.1, Security 7.2, Hibernate 7.4, Jackson 3.1, Tomcat 11, Lettuce 7.8, Flyway 12, Testcontainers 2), Postgres 16, Redis 7.

**Spec:** `docs/superpowers/specs/2026-12-26-spring-boot-4-design.md`

## Global Constraints

- Rules BOOT-1 to BOOT-9 of the spec bind every task.
- `docs/api/contract.txt`, `src/main/resources/db/migration/` and `frontend/src/` must not change.
- Versions: Spring Boot 4.2.1, ShedLock 7.13.0, Bucket4j 8.22.0 (as now), JJWT 0.12.6 (as now).
- No test is deleted, skipped or loosened. An assertion changes only where a class or method was renamed; any other change needs a ruling in the ledger.
- No `use-jackson2-defaults`, no `spring-boot-jackson2`, no deprecated starter.
- Tests that pass at once must be shown able to fail: break the rule, see red, put it back, and write in the ledger what was broken.

## Review Focus

1. A clinic's request reads another clinic's rows because the Hibernate filter behaves differently in 7.4, above all in queries by id, in bulk updates and after `clear()`. (Task 2)
2. A sign-in, refresh or sign-out from before the update still works after it: tokens, cookies, and what is in Redis. (Task 4)
3. Redis with a password, with a user name and password, and through a URL that already carries them: the rate limit connects in each. (Task 2)
4. An address or permission rule matches differently in Security 7 (a trailing slash, an encoded slash, `/actuator/health/**`), and opens or hides something. (Task 2)
5. An error answer or log line of the new JSON library repeats what the patient or clinic typed. (Task 2)

---

### Task 1: Pin today's behaviour (still on 3.5)

**Files:**
- Create: `src/test/java/com/carepath/config/SecretsAtStartupTest.java`
- Create: `src/test/java/com/carepath/config/JsonRulesTest.java`

- [ ] **Step 1: `SecretsAtStartupTest`** (BOOT-1). Start a real `SpringApplicationBuilder` with an empty class, no web server, as `ProductionLoggingGuardTest` does (`boot`, `Empty`), so that `META-INF/spring.factories` is read:

```java
@Test void prodWithoutSecrets_refusesToStart()
    // thrown by boot(prod environment without JWT_SECRET)
    .isInstanceOf(MissingSecretException.class).hasMessageContaining("JWT_SECRET");
@Test void prodWithEverySecret_starts()   // the control: context.isActive() is true
```

- [ ] **Step 2: `JsonRulesTest`** (`@JsonTest`, the application's own mapper; BOOT-2 and BOOT-3):

```java
record Answer(String zebra, Kind kind, LocalDate day, Instant at, BigDecimal price, String apple) {}
enum Kind { FIRST; @Override public String toString() { return "other"; } }
record Request(String fullName, boolean adult, int count) {}

@Test void anAnswer_keepsItsOrderNamesDatesAndNumbers()
    // {"zebra":"z","kind":"FIRST","day":"2026-12-26","at":"2026-12-26T10:00:00Z","price":120.50}   (apple is null)
@Test void anEnum_isReadByItsName()                       // "FIRST" reads; "other" is refused
@Test void aFieldLeftOutOrNull_readsAsFalseAndZero()      // {"full_name":"x"} and {"full_name":"x","adult":null,"count":null}
```

- [ ] **Step 3: Run both on 3.5**, and then the whole backend suite. Expected: PASS. Keep the number of tests of each class in the ledger; Task 2 compares with it.
- [ ] **Step 4: Show they can fail.** Rename the key in `spring.factories`; set `spring.jackson.mapper.sort-properties-alphabetically: true`. Expected: `prodWithoutSecrets_refusesToStart` and `anAnswer_…` FAIL. Put both back.
- [ ] **Step 5: Commit.** "Tests for the start-up check and the JSON rules, before Spring Boot 4"

### Task 2: The upgrade

**Files:**
- Modify: `pom.xml`
- Modify: the 22 files under `src/main` and 93 under `src/test` that the compiler names
- Modify: `src/main/resources/application.yml`, `src/main/resources/META-INF/spring.factories`
- Test: `src/test/java/com/carepath/web/JsonLimitsIT.java`, `src/test/java/com/carepath/config/RateLimitConfigTest.java`

- [ ] **Step 1: `pom.xml`.** Parent 4.2.1, ShedLock 7.13.0. Remove `testcontainers.version`, `jackson-bom.version`, `tomcat.version`, `netty.version`, `postgresql.version`, `log4j2.version`, and correct the comments. Artifacts:

| Now | Then |
|---|---|
| `spring-boot-starter-web` | `spring-boot-starter-webmvc` |
| `spring-boot-starter-aop` | `spring-boot-starter-aspectj` |
| `org.flywaydb:flyway-core` | `spring-boot-starter-flyway` (keep `flyway-database-postgresql`) |
| `org.testcontainers:junit-jupiter`, `postgresql` | `testcontainers-junit-jupiter`, `testcontainers-postgresql` |
| (new, test) | `spring-boot-starter-webmvc-test`, `spring-boot-starter-security-test` |

- [ ] **Step 2: Renames.** `com.fasterxml.jackson.databind` and `.core` become `tools.jackson.…` (annotations stay); `JsonProcessingException` becomes `JacksonException`, which is no longer an `IOException`. In `org.springframework.boot`:

| Class | New package |
|---|---|
| `RedisProperties` → `DataRedisProperties` | `data.redis.autoconfigure` |
| `EndpointRequest` | `security.autoconfigure.actuate.web.servlet` |
| `UserDetailsServiceAutoConfiguration` | `security.autoconfigure` |
| `FlywayConfigurationCustomizer` | `flyway.autoconfigure` |
| `ErrorController` | `webmvc.error` |
| `EnvironmentPostProcessor` | (the root package) |
| `AutoConfigureMockMvc`, `WebMvcTest` | `webmvc.test.autoconfigure` |

`AntPathRequestMatcher.antMatcher(…)` becomes `PathPatternRequestMatcher.pathPattern(…)`. Where a `catch (IOException)` guarded only the JSON, it catches `JacksonException`; `SiteverifyTurnstileVerifier` line 108 guards the network and stays.

- [ ] **Step 3: Redis password.** `RateLimitConfig.redisUri` uses `uri.setAuthentication(username, password)`, or `uri.setAuthentication(password)` without a user name. `RateLimitConfigTest` reads them through `uri.getCredentialsProvider().resolveCredentials().block()`; add `aUserNameAndPassword_areBothSent()`.
- [ ] **Step 4: See the silent changes.** Leave `spring.factories` and `application.yml` as they are, and drop the text limit from `JsonLimits`. Run `mvn -q test -Dtest=SecretsAtStartupTest,JsonRulesTest` and `mvn -q -B -Dit.test=JsonLimitsIT,PatientRegisterIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: FAIL in all four classes. This is the red step for BOOT-1 to BOOT-4.
- [ ] **Step 5: Fix them.** `spring.factories`: key `org.springframework.boot.EnvironmentPostProcessor`. `JsonLimits`: a `JsonMapperBuilderCustomizer` for the decimals and a `JsonFactoryBuilderCustomizer` for `MAX_TEXT`. `application.yml`, with one comment on why:

```yaml
spring:
  jackson:
    deserialization:
      fail-on-null-for-primitives: false
    mapper:
      sort-properties-alphabetically: false
    datatype:
      enum:
        read-enums-using-to-string: false
        write-enums-using-to-string: false
```

- [ ] **Step 6: Text after the JSON** (BOOT-5). Add `textAfterTheJson_is400Malformed()` to `JsonLimitsIT`: a valid clinic search followed by ` {}` answers 400 `MALFORMED_REQUEST`. It passes at once; show it can fail with `fail-on-trailing-tokens: false`.
- [ ] **Step 7: Run the four classes again.** Expected: PASS.
- [ ] **Step 8: Review Focus 1, 4 and 5.** Read the tenant aspect's use of `FilterImpl` against Hibernate 7.4, and add a test for any case that `EveryEndpointNegativeIT` and the tenant tests don't cover. Ask for `/actuator/health/`, `/actuator/health/liveness`, `/index.html/` and an encoded slash, on 3.5 and on 4.2; the answers are the same or the difference is a ruling. Send a made-up national ID inside broken JSON and look for it in the answer and the log (`LogPrivacyIT`).
- [ ] **Step 9: Full backend suite.** `mvn -q verify`. Expected: PASS, `docs/api/contract.txt` unchanged, and each class runs as many tests as in Task 1, plus the ones added since.
- [ ] **Step 10: Commit.** "Move to Spring Boot 4.2.1"

### Task 3: Clean up what 4.2 replaces

**Files:**
- Modify: `src/main/resources/application.yml`, `src/test/java/com/carepath/security/ForwardedHeaderStrategyIT.java` (its comment)
- Modify: `.trivyignore.yaml`, `.github/dependabot.yml` (its comment)
- Modify: `README.md`, `docs/LATER.md`

- [ ] **Step 1: Renamed settings.** Add `spring-boot-properties-migrator` (runtime) for one start with each profile, `dev` and `prod`, and read its report. Expected at least: `server.forward-headers-strategy: native` becomes `server.request.header.forwarded.strategy: web-server`. Rename what it names, then remove the migrator.
- [ ] **Step 2: Prove the address rule.** `ForwardedHeaderStrategyIT` and `ForwardedHeaderTrustedProxyIT` pass; with the setting at `none` the second FAILS. Put it back.
- [ ] **Step 3: Accepted holes** (BOOT-9). Remove every entry of `.trivyignore.yaml` but CVE-2026-142242. Build both images and run the scan as `.github/workflows/ci.yml` does. Expected: exit 0.
- [ ] **Step 4: Documents.** README's stack table says 4.2; the row leaves `docs/LATER.md`; Dependabot's comment names another example.
- [ ] **Step 5: Commit.** "Drop the settings, versions and accepted holes that Spring Boot 4 replaces"

### Task 4: Prove it on the real setup

**Files:**
- Modify only what a check finds.

- [ ] **Step 1: The release check.** `deploy/check/release-check.sh`, with the attack. Expected: every part passes and no answer is a 500.
- [ ] **Step 2: Going back, and people who are signed in** (BOOT-7, Review Focus 2). With the images of `main` and of this branch, on one database and one Redis: start `main`, sign in as staff and as a patient; start this branch, and both sessions still read and refresh; register a patient; start `main` again, and it starts, both sessions work, and the new patient is there. Write the result in the ledger and in the pull request.
- [ ] **Step 3: Start time and memory.** Read both for the two images from Step 2. Expected: within the container's limit in `deploy/server/docker-compose.yml`. Write them down.
- [ ] **Step 4: The full suites**, backend and frontend, as in `CLAUDE.md`. Expected: PASS.
- [ ] **Step 5: Dates** (BOOT-8). Look up the publish date of every version that `pom.xml` names. Any that is under 14 days old goes in the pull request, with the day it is old enough.
- [ ] **Step 6: Fresh review, then a draft pull request** as `CLAUDE.md` says. Its first line says not to merge before 2026-12-31.
