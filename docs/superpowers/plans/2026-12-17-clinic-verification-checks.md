# Clinic Verification Checks Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The server, not only the browser, makes a clinic carry a licence and a phone, refuses a licence another live clinic holds, and refuses to verify a pending clinic without the three recorded checks.

**Architecture:** One Flyway migration (V8) adds an immutable SQL function `carepath_license_key(text)`, a stored generated column `facility.license_key` and a partial unique index over clinics that are not REJECTED. `PlatformAdminService.onboard` pre-checks that key and the index is the backstop; `verify` takes a request body with the checks. The platform console's add-clinic form and review page follow.

**Tech Stack:** Java 21, Spring Boot 3.5, Flyway, Postgres 16, JUnit 5 + Testcontainers; React 18, TypeScript, Vitest + Testing Library.

**Spec:** `docs/superpowers/specs/2026-12-17-clinic-verification-checks-design.md`

## Global Constraints

- Platform routes stay `@PreAuthorize("hasRole('PLATFORM_ADMIN')")`; `AuthorizationCoverageTest` and `DenyByDefaultSecurityTest` must pass.
- JSON snake_case; unknown request fields rejected; errors keep `ErrorResponse` with a fixed `code`.
- New codes: `FACILITY_LICENSE_EXISTS` 409 (adds one field, `existing: {id, name, status}`), `VERIFICATION_CHECKS_REQUIRED` 400, `FACILITY_DETAILS_INCOMPLETE` 422.
- Licence: required, trimmed, Arabic-Indic (٠–٩) and Persian (۰–۹) digits stored as ASCII, at most 100 characters. Clinic phone: required, `^0\d{8,10}$` after the existing normalisation.
- Licence comparison key (one definition, in SQL): digits to ASCII, every whitespace character and `-` removed, upper-case. Clinics with status `PENDING`, `VERIFIED` or `SUSPENDED` may not share a key; `REJECTED` ones may.
- Checks: `LICENCE`, `PHONE`, `ADDRESS`. Required (all three, any order) only when verifying a `PENDING` clinic; a `SUSPENDED` clinic is reinstated with none. The VERIFY audit row's reason is `checks:LICENCE,PHONE,ADDRESS` from PENDING, null on reinstate.
- Shell CSP `'self'` only (no inline script or style, no `style={{}}`). Every new string has `ar` and `en` in `messages.ts`.

## Review Focus

- **The same licence in another spelling** (`١٢٣ ٤٥`, `moh-mn-2024-04417` vs `MOH MN 2024 04417`): refused as the same number. → Task 2 test `onboard_sameLicenceInAnotherSpelling_is409`.
- **Two operators adding the same licence at once:** one 201 and one `409 FACILITY_LICENSE_EXISTS`, never a 500 or two clinics. → Task 2 test `concurrentOnboarding_ofOneLicence_yieldsOneCreatedAndOneExists`.
- **A rejected clinic's licence added again:** allowed. → Task 2 test `onboard_licenceOfARejectedClinic_isAllowed`.
- **Reinstating a suspended clinic** sends no body (the console's reinstate button), and still works. → Task 3 test `verify_fromSuspended_needsNoChecks`.
- **Checks repeated or unknown** (`["LICENCE","LICENCE","PHONE"]`, `["FOO"]`): never counted as complete. → Task 3 test `verify_repeatedOrUnknownChecks_is400`.

---

### Task 1: V8 licence key and the one-live-clinic-per-licence rule

**Files:**
- Create: `src/main/resources/db/migration/V8__facility_license_key.sql`
- Test: `src/test/java/com/carepath/migration/V8FacilityLicenceKeyIT.java`

**Interfaces:**
- Produces: SQL function `carepath_license_key(text) RETURNS text IMMUTABLE` (null in, null out); column `facility.license_key` (generated, stored); index `ux_facility_license_key_live` on `(license_key) WHERE license_key IS NOT NULL AND verification_status IN ('PENDING','VERIFIED','SUSPENDED')`.

- [ ] **Step 1: Write the failing test** `V8FacilityLicenceKeyIT` (pattern of `V7PatientsAccessLogIT`), inserting facilities with plain SQL:
  - `key_foldsDigitsSpacesDashesAndCase`: `SELECT carepath_license_key(' moh-mn ٢٠٢٤ 04417 ')` = `MOHMN202404417`; `carepath_license_key(NULL)` is null.
  - `facility_licenseKey_isGenerated`: inserting `license_number = 'abc-۱۲'` reads back `license_key = 'ABC12'`.
  - `twoLiveClinics_cannotShareAKey`: PENDING `AB-1` then VERIFIED `ab 1` → `DataIntegrityViolationException` naming `ux_facility_license_key_live`.
  - `rejectedClinic_doesNotBlock`: REJECTED (with a `rejection_reason`) `AB-2` then PENDING `AB2` → both rows exist.
  - `noLicence_isNotAKey`: two PENDING facilities with `license_number` NULL → both exist.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=V8FacilityLicenceKeyIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: FAIL (function does not exist).
- [ ] **Step 3: Write V8.** Before adding the column, normalise stored values in place: `UPDATE facility SET license_number = NULLIF(btrim(translate(license_number, '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789')), '')`. The function is `upper(regexp_replace(translate($1, …same…), '[[:space:]-]', '', 'g'))` declared `IMMUTABLE STRICT PARALLEL SAFE`. Column: `license_key VARCHAR(100) GENERATED ALWAYS AS (carepath_license_key(license_number)) STORED`. No grant changes (the app role already has SELECT/INSERT/UPDATE on `facility`; a generated column needs none). If existing live clinics share a key, the index build fails: that is intended (spec, Decisions).
- [ ] **Step 4: Run** the same command. Expected: PASS, 5 tests.
- [ ] **Step 5: Commit** `feat(platform): one live clinic per licence number (V8)`.

### Task 2: Onboarding requires licence and phone and refuses a taken licence

**Files:**
- Modify: `src/main/java/com/carepath/web/dto/OnboardFacilityRequest.java`, `src/main/java/com/carepath/service/PlatformAdminService.java`, `src/main/java/com/carepath/repository/FacilityRepository.java`, `src/main/java/com/carepath/service/DomainError.java`, `src/main/java/com/carepath/web/GlobalExceptionHandler.java`
- Create: `src/main/java/com/carepath/service/LicenceTakenException.java`, `src/main/java/com/carepath/web/dto/LicenceTakenResponse.java`
- Test: `src/test/java/com/carepath/web/FacilityOnboardingIT.java`; every other test that POSTs `/api/v1/platform/facilities` (`PlatformFacilityDetailIT`, `JwtRealmIsolationIT`, `SessionRevalidationIT`, `PlatformFacilityIT`, `PlatformAdminLoginIT`) gets a phone and a unique licence in its body

**Interfaces:**
- Consumes: `carepath_license_key`, `ux_facility_license_key_live` (Task 1).
- Produces: `FacilityRepository.findLiveByLicenceKeyOf(String licence): List<Object[]>` — native, `SELECT id, name, verification_status FROM facility WHERE license_key = carepath_license_key(:licence) AND verification_status IN ('PENDING','VERIFIED','SUSPENDED') ORDER BY id LIMIT 1`; `LicenceTakenException(long id, String name, String status)`; 409 body `{"status":409,"code":"FACILITY_LICENSE_EXISTS",…,"existing":{"id":…,"name":"…","status":"PENDING"}}`.

- [ ] **Step 1: Write the failing tests** in `FacilityOnboardingIT`:
  - `onboard_withoutLicence_is400` and `onboard_withoutPhone_is400`: `VALIDATION_ERROR` with field `license_number` / `phone`; no facility row.
  - `onboard_storesLicenceWithAsciiDigits`: `" MOH-MN-٢٠٢٤-04417 "` is stored as `MOH-MN-2024-04417` (dashes kept for display).
  - `onboard_sameLicenceInAnotherSpelling_is409`: after `MOH-MN-2024-04417`, `moh mn 2024 ٠٤٤١٧` → 409 `FACILITY_LICENSE_EXISTS`, `$.existing.id` = the first, `$.existing.name`, `$.existing.status` = `PENDING`; still one facility, no new person, user or audit row.
  - `onboard_licenceOfARejectedClinic_isAllowed`: reject the first (existing endpoint, with reason), then the same licence → 201.
  - `concurrentOnboarding_ofOneLicence_yieldsOneCreatedAndOneExists`: two threads (pattern of `PatientRegisterIT.concurrentRegistration_…`) → exactly one 201 and one 409 `FACILITY_LICENSE_EXISTS` with `existing`; one facility.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=FacilityOnboardingIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: the six new tests FAIL (201 where 400/409 is expected).
- [ ] **Step 3: Implement.** In `OnboardFacilityRequest`, `@NotBlank` on `phone` and `licenseNumber`, and a compact constructor that trims the licence and converts its Arabic-Indic and Persian digits to ASCII (reuse an existing Java digit helper if one exists, e.g. the one behind `PatientInput.number`). In `onboard`, before saving the facility, `findLiveByLicenceKeyOf(licence)`; a row → `LicenceTakenException`. In `GlobalExceptionHandler`: handle `LicenceTakenException` → 409 with `existing`; in `handleDataIntegrity`, a violation of `ux_facility_license_key_live` → the same 409, its `existing` read with `findLiveByLicenceKeyOf` in a new read-only call (the onboarding transaction has rolled back). The `toString()` of the request stays redacted.
- [ ] **Step 4: Fix the other onboarding callers** listed under Files so each sends `phone` and a licence unique to that test (e.g. `"MOH-T-" + UUID`).
- [ ] **Step 5: Run** the Task 2 command, then `mvn -q -B -Dit.test='Platform*IT,JwtRealmIsolationIT,SessionRevalidationIT,FacilityOnboardingIT' -Dtest='AuthorizationCoverageTest,DenyByDefaultSecurityTest' -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(platform): a clinic needs a licence and a phone, and a licence one live clinic`.

### Task 3: Verify a pending clinic only with the three checks

**Files:**
- Create: `src/main/java/com/carepath/web/dto/VerifyFacilityRequest.java`, `src/main/java/com/carepath/service/VerificationCheck.java`
- Modify: `src/main/java/com/carepath/web/PlatformFacilityController.java`, `src/main/java/com/carepath/service/PlatformAdminService.java`, `src/main/java/com/carepath/service/DomainError.java`
- Test: `src/test/java/com/carepath/web/PlatformFacilityDecisionIT.java`

**Interfaces:**
- Produces: `enum VerificationCheck { LICENCE, PHONE, ADDRESS }`; `record VerifyFacilityRequest(List<VerificationCheck> checks)`; `POST /api/v1/platform/facilities/{id}/verify` body optional (`@RequestBody(required = false)`); `PlatformAdminService.verify(long facilityId, Set<VerificationCheck> checks, long platformAdminId)`.

- [ ] **Step 1: Write the failing tests** in `PlatformFacilityDecisionIT` (update `verify_fromPending` and the other existing verify calls on PENDING clinics to send all three checks):
  - `verify_fromPending_withoutChecks_is400`: no body, and `{"checks":["LICENCE","PHONE"]}` → 400 `VERIFICATION_CHECKS_REQUIRED`; still PENDING; no VERIFY audit row.
  - `verify_fromPending_recordsTheChecks`: all three in any order → 200 VERIFIED; the VERIFY row's reason is `checks:LICENCE,PHONE,ADDRESS`.
  - `verify_repeatedOrUnknownChecks_is400`: `["LICENCE","LICENCE","PHONE"]` → 400 `VERIFICATION_CHECKS_REQUIRED`; `["FOO"]` → 400 (any validation code); still PENDING.
  - `verify_pendingWithoutLicenceOrPhone_is422`: a facility inserted by SQL with `license_number` NULL (and one with `phone` NULL) → 422 `FACILITY_DETAILS_INCOMPLETE` even with all checks.
  - `verify_fromSuspended_needsNoChecks`: verified → suspended → verify with no body → 200 VERIFIED; its VERIFY row's reason is null.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=PlatformFacilityDecisionIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: the new 400/422 tests FAIL (200 returned).
- [ ] **Step 3: Implement.** `verify` reads the facility (404 if none). PENDING: missing licence or phone → `FACILITY_DETAILS_INCOMPLETE`; checks not equal to the full set → `VERIFICATION_CHECKS_REQUIRED`; else `decide` from `{PENDING}` with audit reason `checks:LICENCE,PHONE,ADDRESS` (fixed order). Any other status: `decide` from `{SUSPENDED}` with a null reason, which keeps today's 409 for VERIFIED and REJECTED. A concurrent change between the read and the conditional update stays a 409 (the update's own condition).
- [ ] **Step 4: Run** the Task 3 command, then the Task 2 Step 5 command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(platform): verifying a pending clinic needs the three recorded checks`.

### Task 4: Console: required licence and phone, taken-licence message, checks sent and shown

**Files:**
- Modify: `frontend/src/api/platform.ts`, `frontend/src/api/platform.test.ts`, `frontend/src/screens/platform/AddClinicDialog.tsx`, `frontend/src/screens/platform/ClinicReview.tsx`, `frontend/src/i18n/messages.ts`
- Test: `frontend/src/screens/platform/platform.test.tsx`

**Interfaces:**
- Consumes: the Task 2 409 body and the Task 3 request.
- Produces: `platformApi.verify(id: number, checks?: VerificationCheck[])` with `type VerificationCheck = 'LICENCE' | 'PHONE' | 'ADDRESS'`; `licenceTakenBy(err): {id: number; name: string; status: string} | null`.

- [ ] **Step 1: Write the failing tests.** `platform.test.ts`: `verify sends the checks` (body `{checks:[…]}`), `reinstate sends no body`, `licenceTakenBy reads existing`. `platform.test.tsx`:
  - `add clinic: licence and phone are required` (form errors, no request sent).
  - `add clinic: a taken licence names the clinic that holds it and links to it` (409 → message on the licence field with the name, link to `/platform/clinics/{id}`).
  - `review: Verify sends the three checks` (update the existing Verify test).
  - `review: a clinic with no licence or phone cannot be verified, and says why` (Verify disabled; a note).
  - `review: the history shows the recorded checks` (reason `checks:LICENCE,PHONE,ADDRESS` renders the three check labels, not the raw string).
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/api/platform.test.ts src/screens/platform`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement.** Map `FACILITY_LICENSE_EXISTS`, `VERIFICATION_CHECKS_REQUIRED` (reload and show the form error) and `FACILITY_DETAILS_INCOMPLETE`. Reuse the existing `review.check.*` labels in the history. New strings in `ar` and `en`.
- [ ] **Step 4: Run** `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS, `dist/ is clean`.
- [ ] **Step 5: Commit** `feat(frontend): console enforces licence, phone and the verify checks`.

### Task 5: Docs and end-to-end check

**Files:**
- Modify: `README.md` (Status: the platform console line), `docs/port/PORT-CHECKLIST.md` (the facility-verification rows this touches, e.g. STF-R11, with a `✔` note)

- [ ] **Step 1: E2E in Chromium** against the dev backend and live frontend: add a clinic with no licence (refused in the form); add "عيادة النور" with licence `MOH-MN-٢٠٢٤-04417`; add a second clinic with `moh mn 2024 04417` (refused, names the first, link works); verify the first without ticks (button disabled), then with the three (history shows them); suspend and reinstate (no checklist). Arabic desktop, English desktop and Arabic phone (390×844) screenshots of the form error and the review page. Check `facility.license_key` and the audit reasons in the database.
- [ ] **Step 2:** Update the docs.
- [ ] **Step 3:** `mvn -q verify` and `cd frontend && npm test && npm run typecheck` → PASS.
- [ ] **Step 4:** Commit `docs: clinic verification checks`.
