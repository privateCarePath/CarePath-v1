# Pending Clinic Setup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** While a clinic is PENDING, its admins can join, sign in and invite the team; nothing else opens until the platform verifies it.

**Architecture:** One admission rule (`FacilityAdmission`) decides sign-in, invite acceptance and refresh: VERIFIED admits anyone with a grant, PENDING admits only holders of the ADMIN role. The per-request `FacilityVerificationFilter` lets a PENDING clinic's ADMIN token through to a fixed allowlist (`PendingClinicSetup`) and refuses the rest exactly as today. Verification extends the clinic's open invites; the public clinic search lists PENDING clinics with their status; the staff app reads a new `GET /api/v1/clinic/status`.

**Tech Stack:** Java 21, Spring Boot 3.5 / Spring Security, Postgres 16 + Flyway, Testcontainers ITs; React 18 + TypeScript + Vite, Vitest + Testing Library.

**Spec:** `docs/superpowers/specs/2026-12-17-pending-clinic-setup-design.md`

## Global Constraints

- Deny by default: the setup list is an explicit allowlist of HTTP method + exact path pattern; a path not on it is refused for a PENDING clinic.
- Every refusal keeps today's `403` with code `FACILITY_NOT_VERIFIED` and today's message.
- The gate re-reads `verification_status` by primary key on every request, no cache.
- REJECTED and SUSPENDED clinics: no change, fully refused.
- `/api/v1` paths; DTOs only; snake_case JSON; no national ID anywhere.
- Frontend: Arabic and English strings; CSP `'self'` only, no inline style.
- Commit trailer and no model names in commits (session rules).

## Review Focus

- **An owner who is also a doctor** calls patient endpoints while PENDING → 403 `FACILITY_NOT_VERIFIED`. → Task 2 test `pendingAdminWhoIsAlsoADoctor_cannotReachPatients`.
- **The clinic is rejected while the owner is signed in** → the next request and the next refresh are 403. → Task 1 test `rejectedWhileSignedIn_refreshIs403` and Task 2 test `rejectedWhileSignedIn_setupCallsAre403`.
- **A doctor's invite opened while PENDING** → 403 and the link still works after verification. → Task 1 test `staffInvite_whilePending_is403_andWorksAfterVerification`.
- **A review longer than the invite lifetime** → links still work after verification. → Task 3 test `verify_extendsOpenInvites_evenExpiredOnes`.
- **Path variants of setup endpoints** (trailing slash, other methods, deeper paths) → not treated as setup. → Task 2 test `pathVariants_areNotSetup`.

---

### Task 1: Admission rule for sign-in, invite acceptance and refresh

**Files:**
- Create: `src/main/java/com/carepath/service/FacilityAdmission.java`
- Modify: `src/main/java/com/carepath/domain/Facility.java` (add `isPending()`), `src/main/java/com/carepath/service/AuthService.java`, `src/main/java/com/carepath/service/RefreshTokenService.java`
- Test: `src/test/java/com/carepath/web/PendingClinicAdmissionIT.java`; update the PENDING cases of `AuthIT`, `InviteIT` and `FacilityVerificationGateIT` that assumed an admin is refused

**Interfaces:**
- Produces: `@Component FacilityAdmission` with `void require(long facilityId, Set<StaffType> activeTypes)` — throws `DomainException(FACILITY_NOT_VERIFIED)` unless the facility is VERIFIED, or PENDING and `activeTypes` contains `ADMIN`.
- `AuthService.session(...)` calls it after computing the active types (login and accept-invite both end there; accept-invite activates the grants first, so a throw rolls back the claim, the password and the activation). The separate verified checks in `login` and `acceptInvite` go. `RefreshTokenService.refreshStaff` replaces its verified check with it.

- [ ] **Step 1: Write the failing tests** in `PendingClinicAdmissionIT` (fixtures: onboard through the platform API as the existing ITs do; a staff invite through `POST /api/v1/users/invite` as the admin):
  - `firstAdmin_acceptsInviteWhilePending_andSignsIn` → accept 200 with a token; login 200.
  - `staffInvite_whilePending_is403_andWorksAfterVerification` → a DOCTOR invite accepted while PENDING is 403 `FACILITY_NOT_VERIFIED`; after the platform verifies (with the three checks), the same link → 200.
  - `coAdminInvite_whilePending_isAccepted` → an ADMIN invite from the owner → 200.
  - `pendingRefresh_forAdmin_is200` → the owner's refresh while PENDING → 200.
  - `rejectedWhileSignedIn_refreshIs403` → owner signed in, platform rejects, refresh → 403 `FACILITY_NOT_VERIFIED`; login → 403.
  - `suspendedClinic_adminLogin_is403` → unchanged rule.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=PendingClinicAdmissionIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: the PENDING-admin tests FAIL (403), the rejected/suspended ones pass.
- [ ] **Step 3: Implement** `FacilityAdmission`, `Facility.isPending()`, and the three call sites.
- [ ] **Step 4: Run** the IT, then `AuthIT`, `InviteIT`, `FacilityVerificationGateIT`, `RefreshCookieIT`; update the cases that asserted a PENDING clinic's admin is refused so they assert the new rule, and keep their REJECTED/SUSPENDED cases. Expected: PASS.
- [ ] **Step 5: Commit** `feat(auth): a pending clinic's admins can join and sign in`.

### Task 2: The gate's setup list and the clinic status endpoint

**Files:**
- Create: `src/main/java/com/carepath/security/PendingClinicSetup.java`, `src/main/java/com/carepath/web/ClinicStatusController.java`, `src/main/java/com/carepath/web/dto/ClinicStatusResponse.java`
- Modify: `src/main/java/com/carepath/security/FacilityVerificationFilter.java`
- Test: `src/test/java/com/carepath/web/PendingClinicGateIT.java`

**Interfaces:**
- Consumes: Task 1 (a PENDING clinic's admin can get a token).
- Produces: `PendingClinicSetup.allows(HttpServletRequest request): boolean` — true only for these method + path pairs, matched exactly against the request path within the context (no trailing slash, no extra segments; `{id}` is one segment of digits):
  `GET /api/v1/clinic/status`, `GET /api/v1/clinic/staff`, `GET /api/v1/clinic/staff/pending`, `POST /api/v1/clinic/staff/{id}/cancel`, `POST /api/v1/users/invite`, `POST /api/v1/users/{id}/invite`, `GET /api/v1/users/{id}`.
- The filter: VERIFIED → continue (today); PENDING → continue only if `PendingClinicSetup.allows(request)` and the authenticated principal has `ROLE_ADMIN`, else today's 403 body; anything else → today's 403.
- `GET /api/v1/clinic/status` → `ClinicStatusResponse(String verificationStatus, OffsetDateTime createdAt)` for `CurrentStaff.clinicId()`, `@PreAuthorize("isAuthenticated()")`, `Cache-Control: no-store`.

- [ ] **Step 1: Write the failing tests** in `PendingClinicGateIT` (an owner token for a PENDING clinic from Task 1; the owner onboarded with `also_doctor: true` where noted):
  - `setupCalls_work_whilePending` → each of the seven setup calls answers as it does for a verified clinic (200/201 with valid bodies).
  - `everyOtherEndpoint_isRefused_whilePending` → walks every handler in `RequestMappingHandlerMapping` (expanding `{…}` to `1`), skips `/api/v1/auth/**`, `/api/v1/platform/**`, `/api/v1/portal/**`, `/api/v1/facilities/search`, `/api/v1/health` and the seven setup pairs, calls each with the owner token, and expects 403 with code `FACILITY_NOT_VERIFIED`. The skip list is the test's only allowlist, so a new endpoint fails this test until someone decides.
  - `pendingAdminWhoIsAlsoADoctor_cannotReachPatients` → `POST /api/v1/patients` and `GET /api/v1/patients/search` → 403 `FACILITY_NOT_VERIFIED`.
  - `pathVariants_areNotSetup` → `GET /api/v1/clinic/staff/`, `DELETE /api/v1/clinic/staff/pending`, `GET /api/v1/clinic/staff/pending/x`, `POST /api/v1/users/abc/invite` → not 2xx (403 or 404/405, never reaching a handler as setup). Unit-test `PendingClinicSetup.allows` directly with `MockHttpServletRequest` for the same variants → false.
  - `clinicStatus_saysPendingThenVerified` → PENDING with `created_at`; after verification `VERIFIED`.
  - `rejectedWhileSignedIn_setupCallsAre403` → after rejection, `GET /api/v1/clinic/staff` with the old access token → 403.
  - `verification_opensEverything_onTheNextRequest` → after verification, the owner's existing token reaches `GET /api/v1/patients/search` (200 for an owner who is also a doctor).
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=PendingClinicGateIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: setup and status tests FAIL; refusal tests pass.
- [ ] **Step 3: Implement** `PendingClinicSetup`, the filter branch, the controller and DTO.
- [ ] **Step 4: Run** the IT, then the full `mvn -q -B verify`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(security): a pending clinic reaches the setup calls only`.

### Task 3: Invites outlive a slow review; search lists pending clinics

**Files:**
- Modify: `src/main/java/com/carepath/repository/InviteTokenRepository.java`, `src/main/java/com/carepath/service/PlatformAdminService.java`, `src/main/java/com/carepath/repository/FacilityRepository.java`, `src/main/java/com/carepath/service/FacilitySearchService.java`, `src/main/java/com/carepath/web/dto/FacilitySearchResult.java`
- Test: `src/test/java/com/carepath/web/PlatformFacilityDecisionIT.java`, `src/test/java/com/carepath/web/FacilitySearchIT.java`

**Interfaces:**
- Produces: `InviteTokenRepository.extendOpen(long facilityId, OffsetDateTime until): int` — sets `expiresAt = until` on the facility's invites with `usedAt IS NULL AND supersededAt IS NULL AND expiresAt < until`. `PlatformAdminService.verify`, PENDING branch only, calls it in the same transaction with `now + CarePathSecurityProperties.getInviteTtl()`. Reinstating from SUSPENDED does not.
- `FacilitySearchResult` gains `String verificationStatus` (JSON `verification_status`); search returns PENDING and VERIFIED clinics (never REJECTED or SUSPENDED), same 20 cap and ordering.

- [ ] **Step 1: Write the failing tests:** `verify_extendsOpenInvites_evenExpiredOnes` (set an open invite's `expires_at` to the past with JDBC, verify, the link accepts → 200); `reinstate_doesNotExtendInvites`; `usedAndSupersededInvites_areNotExtended`; in `FacilitySearchIT`: `search_listsPendingClinics_withTheirStatus`, `search_neverListsRejectedOrSuspended`.
- [ ] **Step 2: Run** both ITs. Expected: new tests FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** both ITs, then `mvn -q -B verify`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(platform): invites outlive the review; sign-in search lists pending clinics`.

### Task 4: Staff app: the waiting banner, Team only, search tag

**Files:**
- Modify: `frontend/src/api/clinicAdmin.ts` (or the staff API module that holds clinic calls), `frontend/src/api/staff.ts` (search result type), `frontend/src/state/staffSession.tsx`, `frontend/src/screens/staff/StaffLayout.tsx`, `frontend/src/screens/staff/StaffHome.tsx`, `frontend/src/screens/staff/StaffGate.tsx`, `frontend/src/screens/staff/StaffLogin.tsx`, `frontend/src/screens/staff/InviteStaffPanel.tsx`, `frontend/src/i18n/messages.ts`
- Test: `frontend/src/screens/staff/staff-admin.test.tsx`, `frontend/src/screens/staff/staff-login.test.tsx`

**Interfaces:**
- Consumes: `GET /api/v1/clinic/status` → `{ verification_status, created_at }`; search results with `verification_status`.
- Produces: `useStaffSession().clinicStatus: { status: 'PENDING' | 'VERIFIED' | 'REJECTED' | 'SUSPENDED'; since: string } | null`, loaded after sign-in and on restore.

- [ ] **Step 1: Write the failing tests:**
  - `pending clinic: the owner lands on Team with the waiting banner` (banner text includes the date; no Patients nav item, even for an owner who is also a doctor).
  - `pending clinic: patient pages send the owner to Team`.
  - `pending clinic: the invite panel says the link works once the clinic is verified`.
  - `verified clinic: no banner` (existing flows unchanged).
  - `sign-in search tags a pending clinic "Waiting for review"`.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/staff`. Expected: new tests FAIL.
- [ ] **Step 3: Implement.** A PENDING clinic counts as non-clinical for routing and nav. New strings in `ar` and `en`: banner `"Your clinic is waiting for review since {date}. Invite your team now: they can join, and patients open, once it is verified."`, invite note, search tag.
- [ ] **Step 4: Run** `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS, `dist/ is clean`.
- [ ] **Step 5: Commit** `feat(frontend): owners of a pending clinic set up their team`.

### Task 5: Docs and end-to-end check

**Files:**
- Modify: `README.md` (Status), `docs/port/PORT-CHECKLIST.md` (AUTH-R10, AUTH-R15, TEN-R6/R9 rows with a `✔` note)

- [ ] **Step 1: E2E in Chromium** against the dev backend and live frontend: the platform adds a clinic; the owner opens the invite while PENDING, sets a password, lands on Team with the banner (Arabic desktop, English desktop, Arabic phone 390×844 screenshots); invites a doctor; the doctor's link says not verified; signs out and finds the clinic in search with the tag; signs in again; the platform verifies; the owner's next click shows Patients (owner also a doctor); the doctor's link now works. Check in the database that the doctor's invite `expires_at` moved at verification.
- [ ] **Step 2:** Update the docs.
- [ ] **Step 3:** `mvn -q verify` and `cd frontend && npm test && npm run typecheck` → PASS.
- [ ] **Step 4: Commit** `docs: pending clinic setup`.
