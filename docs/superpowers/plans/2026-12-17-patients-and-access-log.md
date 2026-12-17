# Patients and Access Log Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Clinical staff register, find, open and edit patients, and every patient read or write leaves an append-only access-log row.

**Architecture:** One Flyway migration (V7) adds `patient`, a per-clinic file-number counter and `access_log`. A new `com.carepath.patient` module holds the entity, repository, Arabic name normaliser, lookup cache and services; `com.carepath.audit` holds the access-log writer and the `@AuditPatientAccess` aspect, which runs inside the service transaction. Controllers stay in `com.carepath.web`. The frontend adds a `patients` API client and three screens under `/staff/patients` in the admin shell.

**Tech Stack:** Java 21, Spring Boot 3.5, Flyway, Postgres 16 (`pg_trgm`), Redis, JUnit 5 + Testcontainers; React 18, TypeScript, Vite, Vitest + Testing Library.

**Spec:** `docs/superpowers/specs/2026-12-17-patients-and-access-log-design.md`
**Legacy source (read-only):** `privateCarePath/carePath` @ `7441f2b`, cloned at `/home/user/carepath`; checklist `docs/port/PORT-CHECKLIST.md` §4 and §6.

## Global Constraints

- Patient routes: `@PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")`; the access-log route: `hasRole('ADMIN')`. `AuthorizationCoverageTest` must pass.
- No national ID in any column, log line, URL, response body or `toString()`; only `person.national_id_hash` (existing `NationalIdHasher`). Lookup takes the number in a POST body.
- Tenant: patient reads go through a `TenantScopedRepository`; another clinic's patient is `404 PATIENT_NOT_FOUND`, never 403.
- JSON snake_case; unknown request fields rejected. Errors keep `ErrorResponse` with a fixed `code`; duplicate 409s add one field (`match` or `candidates`).
- New codes: `PATIENT_NOT_FOUND` 404, `PATIENT_EXISTS` 409, `POSSIBLE_DUPLICATE` 409, `MINOR_NOT_SUPPORTED_IN_BETA` 422, `ADULT_ATTESTATION_REQUIRED` 400, `IMMUTABLE_FIELD` 400, `INVALID_PATIENT_SEARCH` 400, `PATIENT_LOOKUP_RATE_LIMITED` 429. Existing: `NATIONAL_ID_INVALID` 400.
- Mobile `^01[0125]\d{8}$`; passport `^[A-Z0-9]{5,20}$` after trim + upper-case; full name 2–200 chars; Arabic-Indic digits are converted to ASCII before any check (backend and frontend).
- Minor rule: age in `Africa/Cairo` today < 21 → `MINOR_NOT_SUPPORTED_IN_BETA`.
- Search cap 50 rows with `truncated`; summaries carry `phone_last4`, never the full mobile.
- Lookup limit: 10 per minute per staff role (`patient-lookup-staff`, fail CLOSED), configured beside `identityCheckStaff` in `CarePathSecurityProperties`.
- Audit actions in this plan: `REGISTER_PATIENT`, `UPDATE_PATIENT`, `VIEW_PROFILE`, `SEARCH_RESULT_SHOWN`. The row commits or rolls back with the action.
- Shell CSP `'self'` only (no CDN, no inline script or style, no `style={{}}`). Every string has `ar` and `en` in `messages.ts`. Phone breakpoint 860px.

## Review Focus

- **Double-click on "Register" or two desks registering the same national ID at once:** one 201 and one `409 PATIENT_EXISTS`, never a 500 or two rows. → Task 4 test `concurrentRegistration_ofTheSamePerson_yieldsOneCreatedAndOneExists`.
- **A patient of another clinic reached by id, file number or national ID:** the same 404 as a patient that doesn't exist, and the lookup cache can't cross clinics. → Task 5 tests `lookup_patientOfAnotherClinic_isTheSame404`, `profile_ofAnotherClinicsPatient_is404`, `search_byFileNumber_neverReturnsAnotherClinic`.
- **A name containing `%` or `_`:** matched literally, not as a wildcard. → Task 5 test `search_treatsPercentAndUnderscoreLiterally`.
- **National ID or mobile typed with Arabic digits or spaces (`٢٩٠٠١…`, `0100 123 4567`):** accepted as the same number. → Task 4 test `register_acceptsArabicDigitsAndSpaces`; Task 8 test `normalises Arabic digits before sending`.
- **An action that fails after its audit row was written (Unknown #19):** no orphan row. → Task 2 test `rowRollsBackWithTheAction`.

---

### Task 1: V7 migration — patient, file numbers, access log

**Files:**
- Create: `src/main/resources/db/migration/V7__patients_and_access_log.sql`
- Test: `src/test/java/com/carepath/migration/V7PatientsAccessLogIT.java`

**Interfaces:**
- Produces tables:
  - `patient(id bigserial, facility_id NN FK facility, person_id NN FK person, file_no bigint NN, identifier_type varchar(20) NN CHECK IN ('NATIONAL_ID','PASSPORT'), passport_number varchar(20), full_name varchar(200) NN, normalized_full_name varchar(200) NN, birth_date date, gender char(1), birth_governorate varchar(50), phone varchar(11) NN, address text, governorate varchar(50), occupation varchar(100), marital_status varchar(20) CHECK, emergency_contact_name varchar(200), emergency_contact_phone varchar(20), emergency_contact_relation varchar(50), blood_type varchar(3) CHECK, created_at timestamptz NN default now(), updated_at timestamptz NN default now())`.
  - Constraints: `UNIQUE(facility_id, person_id)`, `UNIQUE(facility_id, file_no)`, `UNIQUE(facility_id, passport_number) WHERE identifier_type='PASSPORT'`, `CHECK ((identifier_type='PASSPORT') = (passport_number IS NOT NULL))`.
  - Indexes: `GIN(normalized_full_name gin_trgm_ops)`, `(facility_id, phone)`, `(person_id)`.
  - `patient_file_counter(facility_id bigint PK FK facility, last_file_no bigint NN default 0)`.
  - `access_log(id bigserial, facility_id bigint NN, actor_type varchar(10) NN default 'STAFF' CHECK IN ('STAFF','PATIENT'), user_id bigint, staff_role_id bigint, actor_staff_types varchar(120), patient_id bigint, person_id bigint, action varchar(100) NN, "timestamp" timestamptz NN default now())`, no FKs; indexes `(patient_id, "timestamp" DESC, id DESC)`, `(person_id, "timestamp" DESC, id DESC) WHERE person_id IS NOT NULL`; trigger function `carepath_reject_access_log_mutation()` raising on UPDATE and DELETE.
  - `CREATE EXTENSION IF NOT EXISTS pg_trgm`; grants to `carepath_app` in the V5 style: `SELECT, INSERT, UPDATE` on `patient` and `patient_file_counter`, `SELECT, INSERT` only on `access_log`, sequence usage.

- [ ] **Step 1: Failing tests** in `V7PatientsAccessLogIT`: `accessLog_rejectsUpdate`, `accessLog_rejectsDelete`, `patient_samePersonTwiceInOneFacility_violatesUnique`, `patient_samePersonInTwoFacilities_isAllowed`, `patient_fileNoUniquePerFacility`, `patient_passportRequiresPassportNumber_andNationalIdForbidsIt`, `appRole_cannotUpdateOrDeleteAccessLog` (the grant), `trigramIndexExists`.
- [ ] **Step 2:** `mvn -q -Dit.test=V7PatientsAccessLogIT verify` → FAIL (no table).
- [ ] **Step 3:** Write the migration (legacy V29 trigger as reference).
- [ ] **Step 4:** same run → PASS; also `V1FoundationIT..V6PlatformReinviteIT`.
- [ ] **Step 5:** Commit `feat(db): V7 patients, file numbers and the append-only access log`.

### Task 2: Access log writer and the audit aspect (same transaction)

**Files:**
- Create: `src/main/java/com/carepath/audit/AuditAction.java`, `AccessLog.java` (entity, not tenant-filtered, insert-only), `AccessLogRepository.java`, `AccessLogWriter.java`, `AuditPatientAccess.java`, `PatientAccessAuditAspect.java`
- Test: `src/test/java/com/carepath/audit/PatientAccessAuditAspectTest.java` (unit, port of the legacy 12 where they apply), `src/test/java/com/carepath/audit/AccessLogTransactionIT.java`, `ActorStaffTypesIsDisplayOnlyTest.java`

**Interfaces:**
- Produces: `enum AuditAction { REGISTER_PATIENT, UPDATE_PATIENT, VIEW_PROFILE, SEARCH_RESULT_SHOWN }`; `@AuditPatientAccess(action = AuditAction.X, patient = "<SpEL over #result / args>")` resolving to one `Long` or a `Collection<Long>` (one row each, AUD-R4); `AccessLogWriter.recordStaffAccess(AuditAction action, Collection<Long> patientIds)` — reads facility, user, staff role and staff types from the current principal, person id from the patient row, writes in the **caller's** transaction (`Propagation.MANDATORY`).
- The aspect is ordered to run **inside** `@Transactional` (`@Order` lower precedence than the transaction advisor) and only after the method returns.

- [ ] **Step 1: Failing tests:**
  - `AccessLogTransactionIT` with a test-only `@Service` probe: `rowCommitsWithTheAction`; `rowRollsBackWithTheAction` (probe throws after the audited inner call in the same transaction → no row); `failedAuditWriteFailsTheAction` (writer forced to throw → the action's insert is rolled back, response 500 shape); `exceptionLeavesNoRow` (AUD-R2); `collectionResultWritesOneRowPerId`.
  - `PatientAccessAuditAspectTest`: SpEL over `#result.id()`, over `#result.items().![id()]`, null result → no row, missing principal → fails closed.
  - `ActorStaffTypesIsDisplayOnlyTest`: no `@PreAuthorize`/authority check reads `actor_staff_types`.
- [ ] **Step 2:** run them → FAIL.
- [ ] **Step 3: Implement** per Interfaces.
- [ ] **Step 4:** same run → PASS; `ArchitectureTest`, `TenantArchitectureTest`.
- [ ] **Step 5:** Commit `feat(audit): access log written in the action's transaction`.

### Task 3: Arabic name normaliser

**Files:**
- Create: `src/main/java/com/carepath/patient/ArabicNameNormalizer.java` (a Spring bean; the compound fold comes from `PatientNameMatchProperties`, no static state, ID-R14), `PatientNameMatchProperties.java`
- Test: `src/test/java/com/carepath/patient/ArabicNameNormalizerTest.java` (port the legacy 25)

**Interfaces:**
- Produces: `String normalize(String name)` per ID-R12 (NFKC → strip invisible/tatweel → strip diacritics and superscript alef → `أ إ آ ٱ→ا`, `ى→ي`, `ة→ه`, `ؤ→و`, `ئ→ي`, drop `ء` → Arabic-Indic digits → ASCII → collapse spaces, lower-case → fold `عبد ال…` when enabled).

- [ ] **Step 1:** Port the 25 tests against an instance built with the fold on and off.
- [ ] **Step 2:** run → FAIL (no class).
- [ ] **Step 3:** Port the class from the legacy, replacing `configureCompoundFold` with constructor injection.
- [ ] **Step 4:** run → PASS.
- [ ] **Step 5:** Commit `feat(patient): Arabic name normaliser as a bean`.

### Task 4: Register a patient

**Files:**
- Create: `src/main/java/com/carepath/patient/Patient.java` (extends `TenantScopedEntity`), `PatientRepository.java` (`TenantScopedRepository`), `PatientFileNumbers.java`, `PatientService.java` (register only in this task), `DuplicatePatientException.java`; `web/PatientController.java`; DTOs `RegisterPatientRequest`, `PatientResponse`, `PatientSummary`, `DuplicatePatientResponse`
- Modify: `DomainError.java`, `GlobalExceptionHandler.java` (duplicate handler), `PersonIdentityService.java` (`findOrCreateByNationalId(String nationalId, String fullName, String phone): Person`, deriving birth date, sex, governorate via `NationalIdParser`)
- Test: `src/test/java/com/carepath/web/PatientRegisterIT.java`, `src/test/java/com/carepath/web/dto/PatientDtoToStringTest.java`, the coverage tests

**Interfaces:**
- Consumes: Task 1 tables, Task 2 `@AuditPatientAccess`, Task 3 normaliser.
- Produces:
  - `POST /api/v1/patients` body `RegisterPatientRequest(identifierType NATIONAL_ID|PASSPORT, nationalId, passportNumber, fullName, phone, address, governorate, adultAttested Boolean, acknowledgeDuplicateWarning boolean)` → 201 `PatientResponse(id, fileNo, fullName, identifierType, passportNumber, birthDate, age, gender, birthGovernorate, phone, address, governorate, occupation, maritalStatus, emergencyContactName, emergencyContactPhone, emergencyContactRelation, bloodType, createdAt)`.
  - `PatientSummary(id, fileNo, fullName, age, gender, phoneLast4)`.
  - 409 body: `ErrorResponse` fields + `match: PatientSummary` (`PATIENT_EXISTS`) or `candidates: List<PatientSummary>` (`POSSIBLE_DUPLICATE`, at most 5).
  - `PatientFileNumbers.next(long facilityId): long` — `INSERT … ON CONFLICT DO UPDATE SET last_file_no = last_file_no + 1 RETURNING last_file_no`.

- [ ] **Step 1: Failing tests** (`PatientRegisterIT`, using `StaffFixtures` for a verified clinic with a receptionist):
  - `register_byNationalId_derivesBirthDateSexAndGovernorate_andNeverReturnsTheNumber` (no 14-digit run anywhere in the body).
  - `register_under21_is422Minor`; `register_invalidNationalId_is400OnNationalId`.
  - `register_acceptsArabicDigitsAndSpaces` (national ID and mobile).
  - `register_samePersonTwice_is409PatientExists_withMatch`; `register_sameNationalIdAtAnotherClinic_reusesThePerson`.
  - `register_passport_requiresAdultTick` → `ADULT_ATTESTATION_REQUIRED`; `register_passport_storesNoBirthDateOrSex`; `register_samePassportTwice_is409`.
  - `register_sameNameAndPhone_is409PossibleDuplicate_thenAcknowledgeCreates`; `register_sameNormalisedNameAndBirthDate_is409PossibleDuplicate` (spelling `أحمد`/`احمد`).
  - `register_fileNumbersCountPerClinic` (clinic A: 1, 2; clinic B: 1).
  - `concurrentRegistration_ofTheSamePerson_yieldsOneCreatedAndOneExists` (two threads, unique-violation mapped to `PATIENT_EXISTS`).
  - `register_writesOneRegisterPatientRow` with user, staff role and staff types.
  - `register_byAdminOnly_is403`; `register_anonymous_is401`; unknown field → 400.
  - `PatientDtoToStringTest`: request `toString()` redacts the national ID, passport and phone.
- [ ] **Step 2:** `mvn -q -Dit.test=PatientRegisterIT -Dtest=PatientDtoToStringTest verify` → FAIL.
- [ ] **Step 3: Implement** in this order: decode/normalise input → minor check → person (find or create) → exact duplicate (person in facility, or passport in facility) → soft duplicate (normalised name + phone, or normalised name + birth date; skipped when acknowledged) → file number → insert. A `DataIntegrityViolationException` on `ux_patient_facility_person` or the passport index re-reads and throws `PATIENT_EXISTS`.
- [ ] **Step 4:** same run → PASS; then `AuthorizationCoverageTest`, `ErrorSourceHygieneTest`, `ErrorResponseInvariantsTest`.
- [ ] **Step 5:** Commit `feat(patient): register by national ID or passport, with duplicate checks and file numbers`.

### Task 5: Lookup, search, profile and edit

**Files:**
- Create: `src/main/java/com/carepath/patient/PatientLookupCache.java` (Redis, key = facility + national-ID hash, value = patient id, fail-open, legacy TTL), DTOs `LookupPatientRequest`, `PatientSearchResponse`, `UpdatePatientRequest`
- Modify: `PatientService`, `PatientController`, `PatientRepository`, `CarePathSecurityProperties` (`patientLookupStaff` bucket 10/1 min), `RateLimitPolicy` javadoc table
- Test: `src/test/java/com/carepath/web/PatientFindIT.java`, `PatientUpdateIT.java`, `src/test/java/com/carepath/patient/PatientLookupCacheTest.java`, `PatientLookupCacheUnavailableIT.java`

**Interfaces:**
- Produces:
  - `POST /patients/lookup` `{national_id}` → `PatientSummary`; audited `SEARCH_RESULT_SHOWN`.
  - `GET /patients/search?q=&phone=&birth_date=&gender=&file_no=` → `PatientSearchResponse(items: List<PatientSummary>, truncated)`; `file_no` alone is an exact match; `q` needs one of `phone`, `birth_date`, `gender` (`INVALID_PATIENT_SEARCH` otherwise); name match = trigram/contains on the normalised key with `%`/`_` escaped; audited one row per item.
  - `GET /patients/{id}` → `PatientResponse`; audited `VIEW_PROFILE`.
  - `PATCH /patients/{id}` `UpdatePatientRequest(fullName, phone, address, governorate, occupation, maritalStatus, emergencyContactName, emergencyContactPhone, emergencyContactRelation, bloodType, identifierType, passportNumber, nationalId)`: the last three only to be refused when they differ (`IMMUTABLE_FIELD`); null leaves a field, blank clears a nullable one; name change re-normalises; audited `UPDATE_PATIENT`.

- [ ] **Step 1: Failing tests:**
  - `PatientFindIT`: `lookup_findsThePatient_andWritesARow`; `lookup_unknownNumber_andPatientOfAnotherClinic_areTheSame404` (same body; named `lookup_patientOfAnotherClinic_isTheSame404`); `lookup_eleventhInAMinute_is429`; `search_nameNeedsASecondDetail`; `search_matchesArabicSpellingVariants`; `search_treatsPercentAndUnderscoreLiterally`; `search_capsAt50_withTruncated`; `search_writesOneRowPerResult`; `search_showsOnlyPhoneLast4`; `search_byFileNumber_neverReturnsAnotherClinic`; `profile_writesViewProfile`; `profile_ofAnotherClinicsPatient_is404`.
  - `PatientUpdateIT`: `update_changesDetails_andWritesARow`; `update_changingIdentifierType_is400Immutable`; `update_sameIdentifierValue_isAccepted`; `update_nameChangeIsFoundByNewName`; `update_ofAnotherClinicsPatient_is404`; `update_unknownField_is400`.
  - `PatientLookupCacheTest` / `PatientLookupCacheUnavailableIT`: hit re-reads through the tenant filter and is still audited; a cached id from another clinic falls through; Redis down → lookup still works.
- [ ] **Step 2:** run → FAIL.
- [ ] **Step 3: Implement** per Interfaces; the lookup runs the person and patient queries on both miss paths (legacy `NO_SUCH_PERSON` pattern) so the two 404s cost the same.
- [ ] **Step 4:** same run → PASS; then `mvn -q verify` (whole backend) → BUILD SUCCESS.
- [ ] **Step 5:** Commit `feat(patient): lookup, search, profile and edit, each logged`.

### Task 6: The admin's access-log API

**Files:**
- Create: `src/main/java/com/carepath/web/PatientAccessLogController.java`, `src/main/java/com/carepath/audit/AccessLogCursor.java` (opaque keyset cursor over `("timestamp", id)`), DTO `AccessLogPage(items, nextCursor)`, `AccessLogEntry(at, action, actorName, actorStaffTypes)`
- Test: `src/test/java/com/carepath/web/PatientAccessLogIT.java`, `src/test/java/com/carepath/audit/AccessLogCursorTest.java`

**Interfaces:**
- Produces: `GET /api/v1/patients/{id}/access-log?cursor=&size=` (`hasRole('ADMIN')`), newest first, `size` 1–100 default 25; patient checked through the tenant repository (404 otherwise); reading is not audited (AUD-R11).

- [ ] **Step 1: Failing tests:** `accessLog_listsNewestFirst_withActorNames`; `accessLog_pagesWithACursor_noGapsNoRepeats` (31 rows, size 10); `accessLog_tamperedCursor_is400`; `accessLog_size0or101_is400`; `accessLog_ofAnotherClinicsPatient_is404`; `accessLog_byDoctor_is403`; `accessLog_readingIsNotLogged`.
- [ ] **Step 2:** run → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** same run → PASS; `AuthorizationCoverageTest`.
- [ ] **Step 5:** Commit `feat(audit): admin reads a patient's access log`.

### Task 7: Frontend patients client

**Files:**
- Create: `frontend/src/api/patients.ts`, `frontend/src/api/patients.test.ts`
- Modify: `frontend/src/api/http.ts` (`ApiError` gains `readonly body: unknown`, the parsed error JSON), `frontend/src/lib/jwt.ts` only if a helper is needed for `isClinical`

**Interfaces:**
- Consumes: `request<T>` from `http.ts`, the staff auth pair.
- Produces `patientsApi`: `register(input: NewPatient): Promise<Patient>`, `lookup(nationalId)`, `search({q?, phone?, birthDate?, gender?, fileNo?}): Promise<{items: PatientSummary[], truncated: boolean}>`, `get(id)`, `update(id, patch)`; `duplicateOf(error): {kind:'exists', match} | {kind:'possible', candidates} | null`. Types in camelCase, mapped from snake_case.

- [ ] **Step 1: Failing tests:** maps snake_case both ways; national ID only ever in a POST body (never in a URL); `duplicateOf` reads `match` and `candidates`; 404 → `PATIENT_NOT_FOUND`; a 401 refreshes once (existing helper).
- [ ] **Step 2:** `npm test -- patients` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** `npm test && npm run typecheck` → PASS.
- [ ] **Step 5:** Commit `feat(frontend): patients API client`.

### Task 8: Patient screens

**Files:**
- Create: `frontend/src/screens/patients/PatientsPage.tsx` (search + results), `NewPatientDialog.tsx` (sheet on phone), `PatientFile.tsx` (header, notes, Details with edit, empty Visits), `EditDetailsDialog.tsx`, `patients.test.tsx`; styles appended to `frontend/src/styles/admin.css`
- Modify: `App.tsx` (routes `/staff/patients`, `/staff/patients/:id`), `StaffLayout.tsx` (nav: **Patients** for DOCTOR/NURSE/RECEPTIONIST, **Staff** for ADMIN), `StaffHome.tsx` (clinical staff → `/staff/patients`; admin-only → Staff; both → Patients first), `messages.ts`, `Icons.tsx` (`IconPatients`, `IconSearch`)

**Interfaces:**
- Consumes: Task 7 `patientsApi`; the admin shell components; `normalizePhone`, `toWesternDigits` from `lib/normalize.ts`; design canvas `Patient Record` page and `HANDOFF-BASIC.md` doctor-portal row for layout and copy.

- [ ] **Step 1: Failing tests:** `clinical staff land on Patients, admins without a clinical role on Staff`; `search box: 14 digits looks up by national ID, short digits by file number, a name needs mobile or birth date`; `results show mobile last 4 and open the file`; `no result offers "Register as new patient" with the typed name`; `new patient: national ID fills birth date and sex preview; under 21 shows the Beta message`; `normalises Arabic digits before sending`; `passport shows the 21-or-older tick and blocks without it`; `PATIENT_EXISTS shows "Open their file"`; `POSSIBLE_DUPLICATE lists candidates and "This is a different person" resends with acknowledge`; `disables Register while the request is in flight`; `file shows the logged-under-your-name note and no national ID`; `edit details saves and shows IMMUTABLE_FIELD inline`; `a 404 file shows not found, not an error`.
- [ ] **Step 2:** `npm test -- patients` → FAIL.
- [ ] **Step 3: Implement** per the spec's screens.
- [ ] **Step 4:** `npm test && npm run typecheck && npm run build:live && npm run check:no-mock` → PASS.
- [ ] **Step 5:** Commit `feat(frontend): find, register and open patients`.

### Task 9: Checklist, docs, end-to-end check

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (tick the §4 and §6 rows this plan ports; mark ID-R18/reveal and the portal rows as not in this piece), `README.md` (Status), `frontend/README.md` (screens table)

- [ ] **Step 1: E2E in Chromium against the real backend** (dev profile, live frontend): platform adds and verifies a clinic whose owner is also a doctor → owner accepts and invites a receptionist → receptionist registers a patient by national ID typed in Arabic digits → registers the same person again (Open their file) → registers a near-duplicate name with the same mobile (warning, then different person) → a passport patient → finds each by name + mobile, file number and national ID → the doctor opens the file and edits the address. Screenshots: Arabic desktop, English desktop, Arabic phone (390×844) for search, new patient, duplicate warning, file. Check `access_log` rows in the database for each step.
- [ ] **Step 2:** Update the checklist and READMEs.
- [ ] **Step 3:** `mvn -q verify` and `cd frontend && npm test && npm run typecheck` → PASS.
- [ ] **Step 4:** Commit `docs: patients and access log; checklist §4 and §6`.
