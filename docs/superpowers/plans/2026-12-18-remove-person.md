# Remove a Person in One Step Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Removing a staff member from a clinic is one all-or-nothing server action that can never leave the clinic without an active admin.

**Architecture:** A new `ClinicStaffService.removePerson` runs under the clinic's row lock (as `revoke` does), checks the last admin for the whole person, revokes their ACTIVE grants and cancels their PENDING grants and invite link in one transaction. The Remove dialog calls it once.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Security, Postgres 16, Testcontainers ITs; React 18 + TypeScript, Vitest + Testing Library.

**Spec:** `docs/superpowers/specs/2026-12-18-remove-person-design.md`

## Global Constraints

- `/api/v1` paths; DTOs only; snake_case JSON; ADMIN only; tenant from the principal; another clinic's person is `404 STAFF_ROLE_NOT_FOUND`.
- Errors reuse existing codes: `LAST_ADMIN` (409), `STAFF_ROLE_NOT_ACTIVE` (409), `STAFF_ROLE_NOT_FOUND` (404). A refusal changes nothing.
- The per-role `POST /api/v1/clinic/staff/{roleId}/revoke` is unchanged.
- No national ID in any log, email, response or toString.
- Frontend: Arabic and English strings; CSP `'self'` only, no inline style.
- Commit trailer and no model names in commits (session rules).

## Review Focus

- **Two admins remove each other at the same moment** → exactly one succeeds, the other gets `LAST_ADMIN`, both people keep or lose all their roles. → Task 1 `ClinicStaffRemovePersonConcurrencyIT.twoAdminsRemovingEachOther_leaveOneWhole`.
- **The only other admin has an inactive login** → removing the last active admin is `LAST_ADMIN`. → Task 1 `removePerson_lastActiveAdmin_ignoresAnInactiveAdminLogin`.
- **An admin removes themselves while another admin remains** → succeeds; their refresh is refused next. → Task 1 `removePerson_self_whenAnotherAdminRemains`.
- **A person with only an open invite** → `409 STAFF_ROLE_NOT_ACTIVE`, the invite untouched. → Task 1 `removePerson_inviteOnly_is409_andChangesNothing`.
- **A failure partway** (one grant already changed by someone else) → the whole action rolls back. → Task 1 `removePerson_aRoleChangedMeanwhile_rollsBackEverything`.

---

### Task 1: The server action

**Files:**
- Modify: `src/main/java/com/carepath/service/ClinicStaffService.java`, `src/main/java/com/carepath/web/ClinicStaffController.java`
- Test: `src/test/java/com/carepath/web/ClinicStaffIT.java`, Create `src/test/java/com/carepath/web/ClinicStaffRemovePersonConcurrencyIT.java`

**Interfaces:**
- Produces: `POST /api/v1/clinic/staff/people/{personId}/remove`, body `RevokeStaffRequest { reason }`, `204`. `ClinicStaffService.removePerson(long personId, String reason): void`.

- [ ] **Step 1: Write the failing tests** in `ClinicStaffIT` (fixtures as the existing revoke tests use them):
  - `removePerson_revokesEveryRole_withTheReason`: an Admin+Doctor person, another admin removes them → 204; both grants `REJECTED` with the reason; one email.
  - `removePerson_cancelsTheirOpenInvite`: an active Doctor with a PENDING Nurse grant and open invite → after removal the Nurse grant is `REJECTED` ('invite cancelled') and the invite has `superseded_at` set.
  - `removePerson_lastAdmin_is409_andChangesNothing`: the only admin, also a Doctor → 409 `LAST_ADMIN`; both grants still `ACTIVE`.
  - `removePerson_lastActiveAdmin_ignoresAnInactiveAdminLogin`.
  - `removePerson_self_whenAnotherAdminRemains`: 204; the removed admin's refresh is 401/403.
  - `removePerson_inviteOnly_is409_andChangesNothing`.
  - `removePerson_aRoleChangedMeanwhile_rollsBackEverything`: make the conditional update of one grant match nothing (for example by revoking it in a `@MockitoSpyBean` hook or directly in SQL between the read and the write); expect 409 `STAFF_ROLE_NOT_ACTIVE` and every other grant unchanged. If the gap cannot be reached from a test, rule it in the ledger and test the rollback with a unit test on the service instead.
  - `removePerson_anotherClinicsPerson_is404`, `removePerson_requiresAReason` (400), `removePerson_byADoctor_is403`.
  - `ClinicStaffRemovePersonConcurrencyIT.twoAdminsRemovingEachOther_leaveOneWhole`: two Admin+Doctor people remove each other from two threads (pattern of `ClinicStaffRevokeConcurrencyIT`); exactly one 204 and one 409 `LAST_ADMIN`; the survivor has both roles `ACTIVE`, the removed one has none.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test='ClinicStaffIT,ClinicStaffRemovePersonConcurrencyIT' -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: the new tests FAIL (404 for the unmapped route).
- [ ] **Step 3: Implement** `removePerson` per the spec's Design steps 1–5: lock the clinic row, read ACTIVE and PENDING grants with `findByPersonAndClinicAndStatus`, last-admin check with `countOtherActiveAdmins(clinicId, adminGrantId)`, `revokeActive` each ACTIVE grant and `cancelPending` each PENDING grant (any 0 → throw `STAFF_ROLE_NOT_ACTIVE`, which rolls back), `invites.supersede(userId)` for each distinct login, then `sessionStates.evictStaffAfterCommit` per login and one `notifyStaffRoleRejected` after commit. Controller method beside `revoke`.
- [ ] **Step 4: Run** the Step 2 command, then `mvn -q -B verify`. Expected: PASS (the pending-clinic sweep in `PendingClinicGateIT` must refuse the new route too).
- [ ] **Step 5: Commit** `feat(staff): remove a person from the clinic in one step`.

### Task 2: The Remove dialog calls it once

**Files:**
- Modify: `frontend/src/api/clinicAdmin.ts`, `frontend/src/screens/staff/RemoveStaffDialog.tsx`, `frontend/src/screens/staff/StaffAdmin.tsx` (the `otherAdmins` prop goes), `frontend/src/i18n/messages.ts` (`staffAdmin.remove.partial` goes, ar and en)
- Test: `frontend/src/screens/staff/staff-admin.test.tsx`

**Interfaces:**
- Consumes: Task 1's endpoint.
- Produces: `clinicAdminApi.removePerson(personId: number, reason: string): Promise<void>`.

- [ ] **Step 1: Write the failing tests** (replacing the per-role ones):
  - `remove: one request removes the person with the reason` → exactly one POST to `/api/v1/clinic/staff/people/2/remove` with `{ reason }`, no call to `/revoke`, the row leaves the list.
  - `remove: explains LAST_ADMIN and keeps the row` → the server's 409 `LAST_ADMIN` message shows; the row stays.
  - `remove: a person changed meanwhile asks to reload` → 409 `STAFF_ROLE_NOT_ACTIVE` shows `staffAdmin.changed`.
  - Keep `disables the action while the request is in flight`, pointed at the new route.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/staff`. Expected: new tests FAIL.
- [ ] **Step 3: Implement.** One call with `person.grants[0].personId`; drop the loop, the ADMIN-last ordering, the browser last-admin pre-check and the partial message.
- [ ] **Step 4: Run** `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS, `dist/ is clean`.
- [ ] **Step 5: Commit** `feat(frontend): remove a person with one request`.

### Task 3: Docs and end-to-end check

**Files:**
- Modify: `README.md` (Status, the staff list line), `docs/port/PORT-CHECKLIST.md` (the STF rows for revoke and last admin, with a `✔ #5` note)

- [ ] **Step 1: E2E in Chromium** against the dev backend and live frontend: a verified clinic with two Admin+Doctor people; one removes the other from the dialog (one request in the network log, both roles gone, the removed person's open Nurse invite cancelled); then try to remove the remaining admin → LAST_ADMIN shown, nothing changed. Screenshots: Arabic desktop, English desktop, Arabic phone 390×844.
- [ ] **Step 2:** Update the docs.
- [ ] **Step 3:** `mvn -q verify` and `cd frontend && npm test && npm run typecheck` → PASS.
- [ ] **Step 4: Commit** `docs: remove a person in one step`.
