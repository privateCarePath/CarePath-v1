# Admin Screens Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Platform and clinic admin screens, in the design canvas's visual language, backed by seven small backend additions, so a clinic goes from "new" to "staff signed in" in the browser.

**Architecture:** Backend changes follow the existing Controller → Service → Repository + DTO pattern with integration tests on Testcontainers. The frontend adds a shared HTTP helper, a platform client, admin calls on the staff client, a small set of shell components (header, page head, tabs, table, dialog, invite-link panel, icons) styled in `admin.css`, and the screens.

**Tech Stack:** Java 21, Spring Boot 3.5, Flyway, JUnit 5 + Testcontainers; React 18, TypeScript, Vite, Vitest + Testing Library; `qrcode` (new, MIT) for the QR canvas.

**Spec:** `docs/superpowers/specs/2026-12-17-admin-screens-design.md`

## Global Constraints

- Every new route has `@PreAuthorize` (checked by `AuthorizationCoverageTest`); platform routes `hasRole('PLATFORM_ADMIN')`, clinic routes `hasRole('ADMIN')`.
- JSON is snake_case; unknown request fields are rejected (`fail-on-unknown-properties: true`).
- Errors keep the `ErrorResponse` shape with a fixed `code`; the UI maps codes to copy, never shows `message`.
- Invite links: shown once, never stored (no localStorage/sessionStorage, no URL, no log); responses that carry one are `Cache-Control: no-store`.
- Shell CSP is `'self'` only: no CDN icons/fonts, no inline `<script>`, no `<style>` elements, no `style={{…}}` props.
- Arabic is the default locale; every new string has `ar` and `en` in `src/i18n/messages.ts`.
- Phone regex `^0\d{8,10}$`; licence number max 100; reasons max 2000; staff types `ADMIN`, `DOCTOR`, `NURSE`, `RECEPTIONIST`; specialty required for `DOCTOR`.
- Facility statuses `PENDING`, `VERIFIED`, `REJECTED`, `SUSPENDED`; first admin statuses `INVITED`, `INVITE_EXPIRED`, `JOINED`, `NONE`.
- Breakpoint for phone layout: 860px.

## Review Focus

- **Token expires mid-session (15 min access token):** an admin action after expiry should refresh once and retry, not dump the admin to sign-in. → Task 4 test `retries once after a 401 with a refreshed token`.
- **Double-click on "Verify", "Send invite" or "Remove":** must not send two requests. → Task 6/7 tests `disables the action while the request is in flight`.
- **Arabic digits typed in the phone field (٠١٠…):** should be accepted as 010…. → Task 6 test `accepts Arabic-Indic digits in the clinic phone`.
- **Removing the last admin, or yourself:** the server answers `409 LAST_ADMIN`; the dialog must explain it and keep the person listed. → Task 7 test `explains LAST_ADMIN and keeps the row`.
- **Platform session lost on reload:** a reload must land on `/platform/login`, not a broken list. → Task 6 test `a reload without a platform token opens the sign-in`.

---

### Task 1: Onboarding additions, clinic list fields, `REINVITE` action

**Files:**
- Create: `src/main/resources/db/migration/V6__platform_reinvite.sql`
- Modify: `src/main/java/com/carepath/web/dto/OnboardFacilityRequest.java`, `FacilityReviewSummary.java`, `src/main/java/com/carepath/service/PlatformAdminService.java`, `src/main/java/com/carepath/domain/PlatformAdminAuditAction.java`, `src/main/java/com/carepath/web/PlatformFacilityController.java`
- Test: `src/test/java/com/carepath/web/FacilityOnboardingIT.java`, `src/test/java/com/carepath/migration/V6PlatformReinviteIT.java`

**Interfaces:**
- Produces: `OnboardFacilityRequest(type, name, address, phone, timezone, licenseNumber, firstAdmin)`, `FirstAdmin(fullName, email, alsoDoctor: Boolean, specialty)`; `FacilityReviewSummary` gains `phone`, `firstAdminStatus`; `enum FirstAdminStatus { INVITED, INVITE_EXPIRED, JOINED, NONE }` in `com.carepath.service`; `PlatformAdminAuditAction.REINVITE`; `PlatformAdminService.firstAdminStatuses(Collection<Long> facilityIds): Map<Long, FirstAdminStatus>`.

- [ ] **Step 1: Failing tests** in `FacilityOnboardingIT`:
  - `onboard_storesLicenceAndPhone`: POST with `license_number":"MOH-MN-2024-04417","phone":"0862345561"` → 201; `SELECT license_number, phone FROM facility` equals those.
  - `onboard_ownerWhoIsAlsoADoctor_getsTwoPendingGrants`: `first_admin.also_doctor:true, specialty:"Pediatrics"` → staff_role rows `ADMIN` and `DOCTOR`, both `PENDING`, same `app_user_id`; after verify + accept both are `ACTIVE`.
  - `onboard_alsoDoctorWithoutSpecialty_is400` → `code = DOCTOR_SPECIALTY_REQUIRED`.
  - `onboard_badPhone_is400` (`"phone":"12345"`) → 400 `VALIDATION_ERROR` with `field_errors.phone`.
  - `list_showsFirstAdminStatus`: fresh onboard → `first_admin_status = INVITED`; set `invite_token.expires_at` to the past → `INVITE_EXPIRED`; accept → `JOINED`; a fixture facility with no staff → `NONE`.
  - `V6PlatformReinviteIT.reinviteAction_isAllowed`: insert an audit row with `action='REINVITE'` succeeds; `action='BOGUS'` fails.
- [ ] **Step 2:** `mvn -q verify -Dit.test='FacilityOnboardingIT,V6PlatformReinviteIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` → FAIL (unknown field `license_number`, no `first_admin_status`).
- [ ] **Step 3: Implement.** `V6` drops and re-adds `platform_admin_audit_log_action_check` with `REINVITE` added (and the decision constraint treats `REINVITE` like a decision). Request: `@Size(max=100) String licenseNumber`, `@Pattern(regexp="^0\\d{8,10}$") String phone`; `FirstAdmin.alsoDoctor` nullable Boolean, `@Size(max=100) specialty`. Onboard creates the extra `DOCTOR` grant inside the same tenant scope. Status: one query per list call — the facility's first ADMIN grant (lowest id) → its user: `active` → `JOINED`; else newest invite row with `used_at IS NULL AND superseded_at IS NULL`: `expires_at > now()` → `INVITED`, otherwise `INVITE_EXPIRED`; no grant → `NONE`.
- [ ] **Step 4:** Same command → PASS; then `mvn -q -Dtest='AuthorizationCoverageTest,UnknownFieldRejectionTest' test` → PASS.
- [ ] **Step 5:** Commit `feat(platform): licence, owner-doctor and first-admin status on onboarding`.

### Task 2: Clinic detail and first-admin re-invite

**Files:**
- Create: `src/main/java/com/carepath/web/dto/FacilityDetail.java`
- Modify: `PlatformFacilityController.java`, `PlatformAdminService.java`
- Test: `src/test/java/com/carepath/web/PlatformFacilityDetailIT.java`, add both routes to `PlatformFacilityIT.platformRequests`

**Interfaces:**
- Consumes: Task 1's `FirstAdminStatus`, `REINVITE`.
- Produces: `GET /api/v1/platform/facilities/{id}` → `FacilityDetail(FacilityReviewSummary facility, FirstAdmin firstAdmin, List<HistoryEntry> history)`, `FirstAdmin(fullName, email, status, inviteExpiresAt)` (null when `NONE`), `HistoryEntry(action, at, reason)`; `POST /api/v1/platform/facilities/{id}/first-admin/invite` → 201 `InviteResponse` with `no-store`.

- [ ] **Step 1: Failing tests:**
  - `detail_returnsFacilityFirstAdminAndHistory`: onboard, verify → `facility.verification_status=VERIFIED`, `first_admin.email` matches, `first_admin.status=INVITED`, `history[0].action=VERIFY`, `history[1].action=ONBOARD`, no field named `platform_admin_id` or `email` inside history.
  - `detail_unknownFacility_is404` → `FACILITY_NOT_FOUND`.
  - `reinvite_issuesNewLink_oldOneStopsWorking_andIsAudited`: reinvite → 201, `invite_url` matches `/invite#token=`; accepting the old token → 400 `INVITE_INVALID`; new token accepted (after verify) → 200; history contains `REINVITE`; header `Cache-Control` contains `no-store`.
  - `reinvite_afterAdminJoined_is409` → `USER_ALREADY_ACTIVE`.
  - `PlatformFacilityIT.nonPlatformCaller_is403` / `anonymousCaller_is401` cover the two new routes.
- [ ] **Step 2:** run `PlatformFacilityDetailIT,PlatformFacilityIT` → FAIL (404 route).
- [ ] **Step 3: Implement** `PlatformAdminService.detail(long facilityId): FacilityDetail` and `reinviteFirstAdmin(long facilityId, long platformAdminId): IssuedInvite` (find the first ADMIN grant's user under `TenantScope.bind(facilityId)`; active → `USER_ALREADY_ACTIVE`; `invites.issue(facilityId, userId)`; `audit.recordDecision(REINVITE, …)`).
- [ ] **Step 4:** same run → PASS, plus `AuthorizationCoverageTest`.
- [ ] **Step 5:** Commit `feat(platform): clinic detail with history, re-send the first admin's invite`.

### Task 3: Several roles per invite; ids and expiry on staff lists

**Files:**
- Modify: `InviteRequest.java`, `UserService.java`, `PendingStaffInvite.java`, `StaffRosterEntry.java`, `ClinicStaffService.java`
- Test: `InviteIT.java`, `ClinicStaffIT.java`, `UnknownFieldRejectionTest.java`, any other test sending `staff_type` to `/users/invite`

**Interfaces:**
- Produces: `InviteRequest(fullName, email, List<StaffType> staffTypes, specialty)` with `@NotEmpty @Size(max=4)`; distinct enforced (`400 VALIDATION_ERROR`, field `staff_types`); `InviteResponse.staffRoleId` = the first grant's id; `PendingStaffInvite` gains `userId`, `inviteExpiresAt`; `StaffRosterEntry` gains `userId`.

- [ ] **Step 1: Failing tests:**
  - `invite_withTwoRoles_createsTwoPendingGrants_bothActivateOnAccept` (`["ADMIN","DOCTOR"]`, specialty `"Cardiology"`).
  - `invite_duplicateRoles_is400`, `invite_noRoles_is400`, `invite_doctorAmongRoles_needsSpecialty` → `DOCTOR_SPECIALTY_REQUIRED`.
  - `pending_carriesUserIdAndExpiry`: `user_id` equals the invited user, `invite_expires_at` ≈ now + 72h.
  - `roster_carriesUserId`.
  - Existing tests switch `"staff_type":"NURSE"` to `"staff_types":["NURSE"]`.
- [ ] **Step 2:** run `InviteIT,ClinicStaffIT` → FAIL.
- [ ] **Step 3: Implement** in `UserService.invite`: one `StaffRole` per type, specialty set on the `DOCTOR` grant; pending's expiry from the user's open invite row (one query for the page's user ids).
- [ ] **Step 4:** `mvn -q verify` (whole backend suite) → BUILD SUCCESS.
- [ ] **Step 5:** Commit `feat(staff): invite with several roles; ids and expiry on staff lists`.

### Task 4: Frontend API clients and token claims

**Files:**
- Create: `frontend/src/api/http.ts`, `frontend/src/api/platform.ts`, `frontend/src/api/clinicAdmin.ts`, `frontend/src/lib/jwt.ts`
- Modify: `frontend/src/api/staff.ts` (use `http.ts`; export `StaffApiError` unchanged as an alias of `ApiError`)
- Test: `frontend/src/api/http.test.ts`, `platform.test.ts`, `clinicAdmin.test.ts`, `frontend/src/lib/jwt.test.ts`

**Interfaces:**
- Produces:
  - `class ApiError(status, code, retryAfter?, fieldErrors)`; `request<T>(method: 'GET'|'POST', path: string, opts?: { body?: unknown; token?: () => string | null; refresh?: () => Promise<boolean>; turnstile?: string }): Promise<T>` (adds `Authorization: Bearer`; on 401 with `refresh`, refreshes once and retries).
  - `readClaims(token: string): { sub: number; facilityId?: number; staffTypes: StaffType[] } | null` (payload decode only, no verification).
  - `platformApi`: `login(email, password)`, `signOut()`, `hasSession()`, `listClinics(status?)`, `clinic(id)`, `onboard(input)`, `verify(id)`, `reject(id, reason)`, `suspend(id, reason?)`, `reinviteFirstAdmin(id)`; types `ClinicSummary`, `ClinicDetail`, `OnboardInput`, `InviteLink { inviteUrl: string; expiresAt: string }`.
  - `clinicAdminApi`: `roster()`, `pending()`, `invite({ fullName, email, staffTypes, specialty? })`, `reinvite(userId)`, `cancel(roleId)`, `revoke(roleId, reason)`, `me(userId)`; types `RosterEntry`, `PendingInvite`.
- [ ] **Step 1: Failing tests:** `retries once after a 401 with a refreshed token`; `does not retry a second time`; `maps a network failure to code NETWORK`; `readClaims returns staff types from a token payload` (build a fake `header.payload.sig` with base64url JSON `{"sub":"7","facility_id":3,"staff_types":["ADMIN","DOCTOR"]}`); `readClaims returns null for garbage`; `platformApi.onboard sends snake_case with license_number and first_admin.also_doctor`; `clinicAdminApi.invite sends staff_types`; `platform token never touches localStorage or sessionStorage`.
- [ ] **Step 2:** `cd frontend && npx vitest run src/api src/lib/jwt.test.ts` → FAIL.
- [ ] **Step 3: Implement** (snake↔camel mapping done per call, explicitly, no generic converter).
- [ ] **Step 4:** same + `npm test` (old staff tests still pass) → PASS; `npm run typecheck` → clean.
- [ ] **Step 5:** Commit `feat(frontend): platform and clinic-admin API clients`.

### Task 5: Admin shell components and the invite-link panel

**Files:**
- Create: `frontend/src/components/admin/AppHeader.tsx`, `PageHead.tsx`, `Tabs.tsx`, `DataTable.tsx`, `Dialog.tsx`, `Icons.tsx`, `InviteLinkPanel.tsx`, `StateViews.tsx` (Skeleton, Empty, ErrorRetry); `frontend/src/styles/admin.css`; `frontend/src/lib/dates.ts`
- Modify: `frontend/src/main.tsx` (import `admin.css`), `frontend/package.json` (`qrcode`, `@types/qrcode`), `messages.ts`
- Test: `frontend/src/components/admin/invite-link-panel.test.tsx`, `tabs.test.tsx`

**Interfaces:**
- Produces: `<AppHeader brand nav={[{to,label,icon}]} person={{name, detail}} onSignOut />`; `<PageHead title intro? action? />`; `<Tabs items={[{id,label,count?}]} value onChange />` (roving tabindex, arrow keys respect `dir`); `<DataTable columns rows rowKey onRowClick? />` (stacked cards < 860px via `data-label`); `<Dialog title open onClose>`; `<InviteLinkPanel link: InviteLink, clinicName, onClose />`; `formatDate(iso, locale)`, `hoursLeft(iso, now?)`.
- [ ] **Step 1: Failing tests:** `copies the link to the clipboard and says so`; `builds a wa.me link with the clinic name, link and expiry, opened with noopener`; `draws the QR on a canvas when asked` (mock `qrcode.toCanvas`, assert called with the link); `says the link works once and until the expiry date`; `keeps nothing in storage`; Tabs: `marks the current tab with aria-selected and shows counts`, `moves with arrow keys (reversed in RTL)`.
- [ ] **Step 2:** run them → FAIL.
- [ ] **Step 3: Implement.** Visuals per the spec's "Visual design": header bar, accent pill for the current nav item, serif title, tab underline + count chips, table heads in `--color-accent-700` small caps size, surface panels, `.dialog` from Broadsheet. Icons are inline SVG paths (`currentColor`, 20px).
- [ ] **Step 4:** run → PASS; `npm run typecheck`; `npx vitest run src/csp.test.ts` → PASS.
- [ ] **Step 5:** Commit `feat(frontend): admin shell components and invite-link panel`.

### Task 6: Platform screens

**Files:**
- Create: `frontend/src/state/platformSession.tsx`, `frontend/src/screens/platform/PlatformLogin.tsx`, `PlatformClinics.tsx`, `AddClinicDialog.tsx`, `ClinicReview.tsx`, `PlatformLayout.tsx`
- Modify: `frontend/src/App.tsx` (routes `/platform/login`, `/platform`, `/platform/clinics/:id` in both builds), `frontend/src/main.tsx` + `test-utils.tsx` (provider), `messages.ts`, `frontend/src/lib/normalize.ts` (export `toLatinDigits` if not already)
- Test: `frontend/src/screens/platform/platform.test.tsx`

**Interfaces:**
- Consumes: Task 4 `platformApi`, Task 5 components.
- Produces: `usePlatformSession(): { signedIn: boolean; signIn(email, password): Promise<void>; signOut(): void }`.
- [ ] **Step 1: Failing tests:** `a reload without a platform token opens the sign-in`; `signs in and lists pending clinics with counts per tab` (one `listClinics()` call, counts computed client-side); `shows the first admin's status in the list`; `add clinic: validates phone and requires specialty when also a doctor`; `accepts Arabic-Indic digits in the clinic phone`; `add clinic: shows the invite link once and says the admin can join after verification`; `review: Verify stays disabled until all three checks are ticked`; `review: reject needs a reason and offers presets`; `disables the action while the request is in flight`; `review: re-send invite is offered only while the admin hasn't joined`; `shows the decision history`.
- [ ] **Step 2:** run → FAIL.
- [ ] **Step 3: Implement** per the spec's Platform section and visual design.
- [ ] **Step 4:** `npm test && npm run typecheck` → PASS.
- [ ] **Step 5:** Commit `feat(frontend): platform clinics list, add clinic and review`.

### Task 7: Clinic admin screens

**Files:**
- Create: `frontend/src/screens/staff/StaffLayout.tsx`, `StaffAdmin.tsx`, `InviteStaffPanel.tsx`, `RemoveStaffDialog.tsx`
- Modify: `frontend/src/state/staffSession.tsx` (expose `staffTypes`, `isAdmin`, `displayName` from `readClaims` + `clinicAdminApi.me(sub)` after a reload), `frontend/src/screens/staff/StaffHome.tsx` (admins see `StaffAdmin`, others the placeholder inside `StaffLayout`), `messages.ts`
- Test: `frontend/src/screens/staff/staff-admin.test.tsx`

**Interfaces:**
- Consumes: Task 4 `clinicAdminApi`, `readClaims`; Task 5 components.
- [ ] **Step 1: Failing tests:** `non-admins keep the placeholder`; `admins see Active and Invites tabs with counts`; `groups a person's roles into one row ("Admin · Doctor")`; `invite: roles are checkboxes; Doctor requires a specialty; sends staff_types`; `invite: shows the link panel`; `invites tab: shows expiry in hours, resend replaces the link, cancel removes the card`; `remove: needs a reason, revokes the ADMIN grant last`; `explains LAST_ADMIN and keeps the row`; `disables the action while the request is in flight`; `after a reload, shows the person's name from /users/{id}`.
- [ ] **Step 2:** run → FAIL.
- [ ] **Step 3: Implement** per the spec's Clinic admin section.
- [ ] **Step 4:** `npm test && npm run typecheck && npm run build:live && npm run check:no-mock` → PASS.
- [ ] **Step 5:** Commit `feat(frontend): clinic admin staff list, invites and removal`.

### Task 8: Deploy, docs, end-to-end check

**Files:**
- Modify: `deploy/cloudflare/access.tf` (platform app gets a second destination `${local.api_host}/platform`), `deploy/cloudflare/README.md`, `README.md`, `frontend/README.md`
- [ ] **Step 1:** `terraform fmt -check` (if available) or review the HCL by eye; `docker compose config` unaffected.
- [ ] **Step 2: E2E in Chromium against the real backend** (dev profile, live frontend): platform signs in → adds "عيادة النور" with owner also a doctor → verifies with the checklist → owner accepts → owner invites a receptionist → receptionist accepts and signs in → owner removes them; try removing the owner (LAST_ADMIN message). Screenshots: Arabic desktop, English desktop, Arabic phone (390×844) for the platform list, review, staff list, invites, invite panel.
- [ ] **Step 3:** Update READMEs (Status, Known gap: none for admin; platform screens behind Access).
- [ ] **Step 4:** `mvn -q verify` and `cd frontend && npm test && npm run typecheck` → PASS.
- [ ] **Step 5:** Commit `docs: admin screens; platform path behind Cloudflare Access`; push; update the PR.
