# National-ID verification, step 1 (schema + service) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stop keeping any readable copy of a national ID, and add the clinic identity check (method A) as a tested service that records only the outcome.

**Architecture:** Two Flyway migrations: V4 drops the reversible copy, the masked digits and the birth governorate from `person`; V5 adds the insert-only `identity_verification` table. A pure `NationalIdParser` validates the typed number and reads birth date and gender from it. `IdentityVerificationService` checks the staff member, rate-limits per staff role (fail closed), compares or attaches the HMAC fingerprint, and writes one row per attempt. Failure rows are written in their own transaction so they survive the refusal. No HTTP endpoint in this step (A4 adds it).

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA (Hibernate, validate mode), Flyway, PostgreSQL 16, Redis/Bucket4j limiter, JUnit 5, AssertJ, Mockito, Testcontainers.

**Spec:** `docs/superpowers/specs/2026-12-08-national-id-verification-design.md`

## Global Constraints

- No national ID, or any part of one, in any column, log line, exception message, API response, Redis key or `toString()`. Only `HMAC-SHA256(NATIONAL_ID_PEPPER, digits)` via the existing `NationalIdHasher`.
- `person` keeps `national_id_hash`, `date_of_birth`, `gender`. It loses `national_id_enc`, `national_id_masked`, `birth_governorate`.
- `identity_verification`: `method` in `('CLINIC','PHOTO')`; `outcome` in `('VERIFIED','MISMATCH','IN_USE','REVOKED')`; CLINIC rows need `facility_id` and `staff_role_id`. The app role `carepath_app` gets **SELECT, INSERT only**.
- Only an ACTIVE `RECEPTIONIST` or `ADMIN` staff role of the same clinic may verify; only an ACTIVE `ADMIN` may revoke.
- Error codes (D7, fixed messages): `NATIONAL_ID_INVALID`, `NATIONAL_ID_MISMATCH`, `NATIONAL_ID_IN_USE`.
- The verification limiter fails **closed** (`RateLimitUnavailableException` → existing 503 handler).
- `NATIONAL_ID_ENCRYPTION_KEY` stops being a required secret; `NATIONAL_ID_PEPPER` stays.
- Each migration writes its own `carepath_app` grants inside the `IF EXISTS (… 'carepath_app')` block (D6).
- **Plan decisions** (not in the spec): two migrations (V4, V5) instead of one V4; the check digit is **not** checked in step 1 (the legacy algorithm is unverified, ID-R2, and its switch defaults off; A4 ports it); verification limit default **30 per hour per staff role**.

## Review Focus

1. **A receptionist types with an Arabic keyboard or adds spaces** (`٢٩٠٠١٠١٢١٢٣٤٥٦`, `2900 1012 1234 56`): accepted as the same number. Letters, 13 or 15 digits, or `+`/`-` are `NATIONAL_ID_INVALID`. *Task 3.*
2. **The number leaks through a failure path** (an exception message, `toString()`, a log line while a check fails): it must never appear. *Tasks 3 and 4.*
3. **Two desks verify two different people with the same card at the same moment:** exactly one `VERIFIED`, the other `NATIONAL_ID_IN_USE`, and the `IN_USE` row still exists after the rollback. *Task 4.*
4. **A verified patient is checked again:** with the same card, a new `VERIFIED` row and no error; with a different card, `MISMATCH`, and the stored fingerprint, birth date and gender are unchanged. *Task 4.*
5. **Redis is down when a check starts:** 503 `RATE_LIMIT_UNAVAILABLE`, no row written, the person untouched. *Task 5.*

---

### Task 1: Drop the reversible national-ID copy and its secret

**Files:**
- Create: `src/main/resources/db/migration/V4__drop_reversible_national_id.sql`
- Create: `src/test/java/com/carepath/migration/V4DropReversibleNationalIdIT.java`
- Delete: `src/main/java/com/carepath/security/NationalIdCipher.java`, `src/test/java/com/carepath/security/NationalIdCipherTest.java`
- Modify: `src/main/java/com/carepath/domain/Person.java` (remove `nationalIdMasked`, `nationalIdEnc`, `birthGovernorate` and their accessors; javadoc no longer mentions the cipher)
- Modify: `src/main/java/com/carepath/service/PersonIdentityService.java` (remove `mask(String)`)
- Modify: `src/main/java/com/carepath/security/CarePathSecurityProperties.java` (remove `nationalIdEncryptionKey`)
- Modify: `src/main/java/com/carepath/config/RequiredSecretsEnvironmentPostProcessor.java` (remove the `NATIONAL_ID_ENCRYPTION_KEY` entry; keep its dev default in `RequiredSecrets.KNOWN_DEV_DEFAULTS`)
- Modify: `src/main/resources/application.yml`, `application-dev.yml`, `src/test/resources/application-test.yml` (remove `national-id-encryption-key`)
- Modify tests: `RequiredSecretsEnvironmentPostProcessorTest` (lines ~138, ~167, ~206), `ProductionLoggingGuardTest` (~150), `PersonToStringTest`, `PersonIdentityServiceTest` (drop the `mask` tests and the enc/masked asserts), `V2FacilityStaffIT.droppedLegacyColumnsAreAbsent` (delete the `national_id_enc … isTrue()` line)
- Modify docs: `deploy/server/.env.example`, `deploy/server/docker-compose.yml`, `deploy/server/README.md` (the pepper is now the one identity secret: lose it and new cards can't be matched to existing fingerprints); `docs/port/PORT-CHECKLIST.md` (mark ID-R5 and ID-R18 "not ported (D17)", ID-R6 "masked column dropped (D17)"); `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (add **D17**: national IDs are kept only as the HMAC fingerprint; verification is in person first, by photo later; spec link)

**Interfaces:**
- Produces: `Person` with only `nationalIdHash`, `dateOfBirth`, `gender` as identity fields. No `NationalIdCipher` bean.

- [ ] **Step 1: Write the failing migration test** `V4DropReversibleNationalIdIT extends IntegrationTest`:
  - `reversibleNationalIdColumnsAreGone()`: `column("person", c)` is false for `national_id_enc`, `national_id_masked`, `birth_governorate`, and true for `national_id_hash`, `date_of_birth`, `gender` (query `information_schema.columns`, as `V2FacilityStaffIT.column` does).
- [ ] **Step 2: Run** `mvn -B verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=V4DropReversibleNationalIdIT`. Expected: FAIL (the columns exist).
- [ ] **Step 3: Write V4**: `ALTER TABLE person DROP COLUMN national_id_enc, DROP COLUMN national_id_masked, DROP COLUMN birth_governorate;` with a header comment citing D17. No grant changes.
- [ ] **Step 4: Remove the cipher, the fields, the property and the secret** as listed under Files, and update the listed tests and docs.
- [ ] **Step 5: Run** `mvn -B verify`. Expected: BUILD SUCCESS. `grep -rn "NationalIdCipher\|national_id_enc\|national-id-encryption-key\|NATIONAL_ID_ENCRYPTION_KEY" src deploy` prints only the `KNOWN_DEV_DEFAULTS` entry and its test.
- [ ] **Step 6: Commit** `feat: keep national IDs only as the HMAC fingerprint (D17)`.

### Task 2: The `identity_verification` table and entity

**Files:**
- Create: `src/main/resources/db/migration/V5__identity_verification.sql`
- Create: `src/main/java/com/carepath/domain/VerificationMethod.java`, `VerificationOutcome.java`, `IdentityVerification.java`
- Create: `src/main/java/com/carepath/repository/IdentityVerificationRepository.java`
- Create: `src/test/java/com/carepath/migration/V5IdentityVerificationIT.java`

**Interfaces:**
- Produces:
  - `enum VerificationMethod { CLINIC, PHOTO }` and `enum VerificationOutcome { VERIFIED, MISMATCH, IN_USE, REVOKED }`, stored as `@Enumerated(EnumType.STRING)`.
  - `IdentityVerification`: not tenant-scoped; immutable (`@org.hibernate.annotations.Immutable`); fields `id, personId, method, outcome, facilityId, staffRoleId, providerRef, createdAt` (`createdAt` DB-generated, as `Person.createdAt`). Factory: `static IdentityVerification atClinic(long personId, VerificationOutcome outcome, long facilityId, long staffRoleId)`. `toString()` names id, method and outcome only.
  - `interface IdentityVerificationRepository extends Repository<IdentityVerification, Long>` with `IdentityVerification save(IdentityVerification row)` and `Optional<IdentityVerification> findFirstByPersonIdOrderByCreatedAtDescIdDesc(Long personId)`.

- [ ] **Step 1: Write the failing test** `V5IdentityVerificationIT`:
  - `clinicRowNeedsFacilityAndStaffRole()`: a CLINIC insert with null `facility_id` fails on `ck_identity_verification_clinic_actor`; with both set it inserts 1 row.
  - `methodAndOutcomeAreClosedLists()`: `method='SMS'` fails on `ck_identity_verification_method`; `outcome='PENDING'` fails on `ck_identity_verification_outcome`.
  - `photoRowNeedsNoStaff()`: `method='PHOTO', outcome='VERIFIED', provider_ref='chk_1'` with null facility and staff role inserts.
  - `appRoleIsSelectInsertOnly()`: `has_table_privilege('carepath_app','identity_verification',p)` is true for SELECT and INSERT, false for UPDATE and DELETE. (`V2FacilityStaffIT.appRoleHasNoDelete` keeps covering DELETE for every table.)
  - `latestRowIsFoundFirst()`: save three rows for one person through the repository; `findFirstBy…` returns the last saved.
- [ ] **Step 2: Run** `mvn -B verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=V5IdentityVerificationIT`. Expected: FAIL (no table).
- [ ] **Step 3: Write V5**: the table from the spec with FKs to `person`, `facility`, `staff_role`; named checks `ck_identity_verification_method`, `ck_identity_verification_outcome`, `ck_identity_verification_clinic_actor` (`method <> 'CLINIC' OR (facility_id IS NOT NULL AND staff_role_id IS NOT NULL)`); `ix_identity_verification_person (person_id, created_at DESC, id DESC)`; grants `SELECT, INSERT` on the table and `USAGE, SELECT` on `identity_verification_id_seq`.
- [ ] **Step 4: Write the enums, entity and repository.**
- [ ] **Step 5: Run** the same command, then `mvn -B -q test -Dtest='ArchitectureTest,TenantArchitectureTest'`. Expected: PASS.
- [ ] **Step 6: Commit** `feat: identity_verification table, insert-only for the app role`.

### Task 3: `NationalIdParser`

**Files:**
- Create: `src/main/java/com/carepath/identity/NationalIdParser.java`, `src/main/java/com/carepath/identity/ParsedNationalId.java`
- Create: `src/test/java/com/carepath/identity/NationalIdParserTest.java`
- Modify: `src/main/java/com/carepath/service/DomainError.java` (add `NATIONAL_ID_INVALID(HttpStatus.BAD_REQUEST, "This is not a valid national ID number")`)

**Interfaces:**
- Produces:
  - `record ParsedNationalId(String digits, LocalDate dateOfBirth, String gender)`, where `gender` is `"M"` or `"F"`. Its `toString()` is `ParsedNationalId[redacted]`.
  - `final class NationalIdParser` with `static ParsedNationalId parse(String raw, LocalDate today)`. It throws `DomainException(DomainError.NATIONAL_ID_INVALID)` for any invalid input, never with the input in a message.

Rules, in order:
1. Null → invalid.
2. Convert Arabic-Indic (`٠`–`٩`) and Extended Arabic-Indic (`۰`–`۹`) digits to ASCII.
3. Remove all whitespace.
4. The result must match `^[23]\d{13}$`.
5. Century: digit 1 is `2` → 1900s, `3` → 2000s.
6. Digits 2–7 are `YYMMDD`. They must form a real date, not after `today`.
7. Digits 8–9 are the governorate. It must be one of `01 02 03 04 11 12 13 14 15 16 17 18 19 21 22 23 24 25 26 27 28 29 31 32 33 34 35 88`.
8. Digit 13: odd → `M`, even → `F`.
9. Digit 14 (check digit): not checked in step 1.

- [ ] **Step 1: Write failing tests** in `NationalIdParserTest` (fixed `today = 2026-12-08`):
  - `parsesAValidNumber()`: `parse("29001011234567", today)` → digits `29001011234567`, birth date `1990-01-01`, gender `F` (digit 13 = `6`).
  - `parsesAMaleTwentyFirstCenturyNumber()`: `parse("30512310112351", today)` → `2005-12-31`, `M`.
  - `acceptsArabicIndicDigitsAndSpaces()`: `parse("٢٩٠٠١٠١١٢٣٤٥٦٧", today)` and `parse(" 2900 1011 2345 67 ", today)` both equal `parse("29001011234567", today)`.
  - `rejectsInvalid()` (parameterized), each throwing `DomainException` with error `NATIONAL_ID_INVALID`:
    - `null`
    - `""`
    - `"2900101123456"` (13 digits)
    - `"290010112345678"` (15 digits)
    - `"19001011234567"` (century `1`)
    - `"29002301234567"` (Feb 30)
    - `"32701011234567"` (2027, after `today`)
    - `"29001019934567"` (governorate `99`)
    - `"2900101123456A"`
    - `"+2900101123456"`
    - `"2900-101-1234567"`
  - `failuresNeverCarryTheInput()`: for every invalid case above, the thrown exception's `getMessage()` and `toString()` contain no run of 7 or more digits of the input.
  - `toStringIsRedacted()`: `parse(...).toString()` doesn't contain `29001011234567`.
- [ ] **Step 2: Run** `mvn -B -q test -Dtest=NationalIdParserTest`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** `NationalIdParser.parse` and `ParsedNationalId`. Use `LocalDate.of` inside a `try` and catch `DateTimeException` for impossible dates.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat: national-ID parser (format, date, governorate, gender)`.

### Task 4: `IdentityVerificationService` (verify, revoke, status)

**Files:**
- Create: `src/main/java/com/carepath/service/IdentityVerificationService.java`, `src/main/java/com/carepath/service/IdentityVerificationRecorder.java`, `src/main/java/com/carepath/service/VerificationStatus.java`
- Modify: `src/main/java/com/carepath/repository/PersonRepository.java`
- Modify: `src/main/java/com/carepath/service/DomainError.java`
- Create: `src/test/java/com/carepath/service/IdentityVerificationServiceIT.java`

**Interfaces:**
- Consumes:
  - `NationalIdParser.parse(String, LocalDate)` and `ParsedNationalId` (Task 3)
  - `IdentityVerification.atClinic(...)` and `IdentityVerificationRepository` (Task 2)
  - `NationalIdHasher.hash(String)`
  - `StaffRoleRepository.findByIdAndClinicId(Long, Long)`
- Produces:
  - `PersonRepository.attachNationalId`: `int attachNationalId(@Param("id") Long id, @Param("hash") String hash, @Param("dob") LocalDate dob, @Param("gender") String gender)`
    - JPQL `update Person p set p.nationalIdHash = :hash, p.dateOfBirth = :dob, p.gender = :gender where p.id = :id and p.nationalIdHash is null`
    - `@Modifying(flushAutomatically = true, clearAutomatically = true)`
  - `record VerificationStatus(boolean verified, VerificationMethod method, Long facilityId, OffsetDateTime at)` with `static VerificationStatus notVerified()`.
  - `IdentityVerificationRecorder.recordFailure`: `@Transactional(propagation = REQUIRES_NEW) void recordFailure(long personId, VerificationOutcome outcome, long facilityId, long staffRoleId)`. Only `MISMATCH` and `IN_USE` are allowed; anything else throws `IllegalArgumentException`.
  - `IdentityVerificationService`:
    - `@Transactional VerificationStatus verifyAtClinic(long personId, String nationalId, long facilityId, long staffRoleId)`
    - `@Transactional void revoke(long personId, long facilityId, long staffRoleId)`
    - `@Transactional(readOnly = true) VerificationStatus status(long personId)`
  - New `DomainError` values:

    | Error | Status | Message |
    |---|---|---|
    | `PERSON_NOT_FOUND` | 404 | "No such person" |
    | `IDENTITY_CHECK_NOT_ALLOWED` | 403 | "Only receptionists and clinic administrators can verify identity" |
    | `NATIONAL_ID_MISMATCH` | 409 | "This ID card does not match the person's record" |
    | `NATIONAL_ID_IN_USE` | 409 | "This ID is already registered to another person" |
    | `IDENTITY_NOT_VERIFIED` | 409 | "This person's identity is not verified" |

`verifyAtClinic` flow:
1. Look up the staff role with `findByIdAndClinicId(staffRoleId, facilityId)`. It must be active with type `RECEPTIONIST` or `ADMIN`; otherwise throw `IDENTITY_CHECK_NOT_ALLOWED`.
2. Load the person; if missing, throw `PERSON_NOT_FOUND`.
3. Parse the number with `parse(nationalId, LocalDate.now(ZoneOffset.UTC))`, then hash `parsed.digits()`.
4. **Person already has a fingerprint:**
   - Equal to the new hash → save `VERIFIED`.
   - Different → `recordFailure(MISMATCH)`, then throw `NATIONAL_ID_MISMATCH`.
5. **Person has no fingerprint:**
   - `findByNationalIdHash(hash)` finds another person → `recordFailure(IN_USE)`, throw `NATIONAL_ID_IN_USE`.
   - Otherwise call `attachNationalId`:
     - It throws `DataIntegrityViolationException` (a concurrent attach elsewhere) → `recordFailure(IN_USE)`, throw `NATIONAL_ID_IN_USE`.
     - It returns 0 (another desk attached to this same person first) → re-read the person and continue from step 4.
     - Otherwise save `VERIFIED`.
6. Return `status(personId)`.

`revoke` flow:
1. The staff role must be an ACTIVE `ADMIN` of `facilityId`; otherwise throw `IDENTITY_CHECK_NOT_ALLOWED`.
2. The person's latest row must be `VERIFIED`; otherwise throw `IDENTITY_NOT_VERIFIED`.
3. Save a `REVOKED` row with this facility and staff role.

`status(personId)`: `verified` is true only when the person's latest row is `VERIFIED`.

- [ ] **Step 1: Write the failing tests** in `IdentityVerificationServiceIT extends IntegrationTest`. Use `StaffFixtures` for clinics and staff, and `PersonIdentityService.createWithoutNationalId` for people.
  - `receptionistVerifiesAPersonWithoutAFingerprint()`:
    - status is verified, method `CLINIC`, facility matches
    - the person's `national_id_hash` equals `hasher.hash("29001011234567")`, `date_of_birth` is `1990-01-01`, `gender` is `F`
    - exactly one row, outcome `VERIFIED`
  - `adminMayVerify_doctorAndNurseMayNot()`:
    - `DOCTOR` and `NURSE` fail with `IDENTITY_CHECK_NOT_ALLOWED`
    - a `RECEPTIONIST` of another clinic (wrong `facilityId`) fails the same way
    - a revoked receptionist fails the same way
    - no rows are written for any of these
  - `sameCardAgainAddsAVerifiedRow()`: verifying twice with the same card gives 2 `VERIFIED` rows and no error.
  - `differentCardIsAMismatchAndChangesNothing()`:
    - the second card `29501011234565` fails with `NATIONAL_ID_MISMATCH`
    - the hash, birth date and gender are unchanged
    - the latest row is `MISMATCH`
    - status is no longer verified
  - `cardOfAnotherPersonIsInUse()`:
    - person B with that card fails with `NATIONAL_ID_IN_USE`
    - B's hash stays null
    - an `IN_USE` row exists for B
  - `concurrentChecksOfOneCardOnTwoPeopleVerifyExactlyOne()`:
    - two threads with a `CountDownLatch` call `verifyAtClinic` for persons A and B with the same card
    - exactly one returns verified and one throws `NATIONAL_ID_IN_USE`
    - the loser's `IN_USE` row is present
  - `invalidNumberWritesNoRow()`: `"123"` fails with `NATIONAL_ID_INVALID` and no row is written.
  - `numberNeverReachesTheLogs(CapturedOutput output)` (`@ExtendWith(OutputCaptureExtension.class)`): run one success, one mismatch, one in-use and one invalid check; `output.getAll()` contains none of the card numbers used.
  - `adminRevokes_receptionistMayNot()`:
    - a receptionist's revoke fails with `IDENTITY_CHECK_NOT_ALLOWED`
    - an admin's revoke writes `REVOKED`, and status becomes not verified
    - a second revoke fails with `IDENTITY_NOT_VERIFIED`
  - `unknownPersonIsNotFound()`: fails with `PERSON_NOT_FOUND`.
- [ ] **Step 2: Run** `mvn -B verify -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=IdentityVerificationServiceIT`. Expected: FAIL (classes missing).
- [ ] **Step 3: Implement** the repository method, the recorder, `VerificationStatus`, the service and the new `DomainError` values.
- [ ] **Step 4: Run** the same command, then `mvn -B -q test -Dtest='ErrorResponseInvariantsTest,ArchitectureTest'`. Expected: PASS.
- [ ] **Step 5: Commit** `feat: clinic identity check that keeps only the outcome`.

### Task 5: Per-staff rate limit, fail closed

**Files:**
- Modify: `src/main/java/com/carepath/security/CarePathSecurityProperties.java`. Add `RateLimit.identityCheckStaff = new Bucket(30, Duration.ofHours(1))` with a getter, bound from `carepath.security.rate-limit.identity-check-staff`.
- Modify: `src/main/java/com/carepath/service/IdentityVerificationService.java`.
- Modify: `src/main/java/com/carepath/service/DomainError.java`. Add `IDENTITY_CHECK_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many identity checks; please wait and try again")`.
- Modify: `src/main/java/com/carepath/security/RateLimitPolicy.java`. Update the class javadoc: the bucket table gains a row for the identity check (a service-level bucket keyed by staff role), and the AUTH-R4 sentence becomes "no bucket key is ever derived from a national ID".
- Create: `src/test/java/com/carepath/service/IdentityVerificationRateLimitTest.java` (Mockito unit test).

**Interfaces:**
- Consumes: `RateLimitConfig.limiter(String bucketName, int capacity, Duration window, FailMode failMode)` and `RateLimiter.tryConsume(String key)`.
- Produces: the bucket `identity-check-staff`, keyed `"staff-role:" + staffRoleId` and created with `FailMode.CLOSED`. The service has two constructors:
  - the `@Autowired` one takes `RateLimitConfig` and `CarePathSecurityProperties` and builds the limiter;
  - a package-private one takes a `RateLimiter` directly, for tests.

`verifyAtClinic` consumes one token **first**, before the staff-role check and the parse, so invalid and refused attempts count too. If `tryConsume` returns false, it throws `IDENTITY_CHECK_RATE_LIMITED`. `revoke` and `status` aren't limited.

- [ ] **Step 1: Write failing tests** in `IdentityVerificationRateLimitTest`, using mocked repositories, recorder and hasher:
  - `refusedTokenStopsBeforeAnyLookup()`: the limiter returns false, so the call throws `IDENTITY_CHECK_RATE_LIMITED`; `verifyNoInteractions` on the staff-role, person and verification repositories and the recorder.
  - `unavailableStoreFailsClosed()`: the limiter throws `RateLimitUnavailableException`, which propagates unchanged; there are no repository interactions.
  - `keyIsTheStaffRoleNeverTheNumber()`: capture the key passed to `tryConsume` and check it equals `"staff-role:42"`.
- [ ] **Step 2: Run** `mvn -B -q test -Dtest=IdentityVerificationRateLimitTest`. Expected: FAIL.
- [ ] **Step 3: Implement** the bucket property, the constructor pair and the consume-first check.
- [ ] **Step 4: Run** the same command, then `mvn -B verify`. Expected: BUILD SUCCESS. `IdentityVerificationServiceIT` still passes, because 30 per hour isn't reached.
- [ ] **Step 5: Add a line** to `docs/LATER.md`: "Photo identity check (method B): provider with a data-processing agreement Egyptian law allows; switch `carepath.identity.photo.enabled`; spec 2026-12-08". Commit as `feat: rate-limit identity checks per staff member, fail closed`.
