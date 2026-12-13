# Phase A1 — Facility + Staff Core Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Facilities, staff, and the platform operator, on top of A0. A1 adds:
- the `person` spine, with HMAC national-ID hashing and AES-GCM encryption;
- departments, app users and staff grants;
- the facility verification gate;
- a seeded platform admin who can onboard a clinic in one call, then verify, reject or suspend it;
- a staff roster where clinic admins can revoke grants.

**Architecture:** As A0: one Maven module, package `com.carepath`, legacy class names, ported class-for-class unless this plan names a change. Schema in `V2__facility_staff.sql`.

**Tech Stack:** As A0. No new dependencies.

**Spec:** `docs/port/PORT-CHECKLIST.md` §5 (Staff / facility), §2 (TEN-R6, R8, R9), §4 (ID-R4…R6 only), §1.6 (seeder race), `docs/port/A0-CARRIES.md` (A1 rows), and roadmap decisions D9–D12.

**Legacy source:** `privateCarePath/carePath` @ `7441f2b`. **Read the legacy class before porting it.** Keep its behaviour unless this plan names a change. If legacy contradicts the plan in a way not listed here, stop and ask.

## Decisions this plan carries (2026-11-29)

| # | Decision | Effect on A1 |
|---|---|---|
| D9 | **`person` moves from A4 to A1.** `staff_role.person_id` is a required FK to `person`, so grants can't exist without it. The national-ID hash becomes **HMAC-SHA256** keyed with `NATIONAL_ID_PEPPER`, replacing SHA-256(pepper ‖ id). There's no data yet, so changing the scheme costs nothing now. | Closes Unknown #15. `NATIONAL_ID_PEPPER` min length rises 16 → 32. A4 keeps the parser, patient, search and lookup. |
| D10 | **One-call clinic onboarding.** `POST /api/v1/platform/facilities` creates the facility (`PENDING`), the first admin's `person` and inactive `app_user`, and a `PENDING` ADMIN grant, in one transaction. A2 adds the invite token and sends it automatically when the grant is created. | Closes Unknown #5. |
| D11 | **No approve/reject queue in Beta.** Public staff signup is out of scope, so every PENDING grant comes from an invite, and accepting the invite activates it (AUTH-R15, A2). `revoke` stays. | Closes Unknown #13. Approve/reject endpoints and their tests are not ported. |
| D12 | **Out-of-scope legacy columns are dropped.** Columns: `app_user.role`, `app_user.license_number`, `staff_role.syndicate_number`, `staff_role.id_document_id`, `staff_role.requested_staff_type`, `staff_role.approved_by_staff_role_id`, `staff_role.approved_at`. Staff types: `LAB_TECHNICIAN`, `RADIOLOGIST`, `BILLING_OFFICER`. | Closes Unknown #14 for A1's tables. `patient.*`, `visit.*` and `access_log.*` columns are decided in their own phases. |

## Review amendments (2026-11-30)

A review of this plan against `main` and legacy `7441f2b` changed the following. Where an amendment and a task disagree, the amendment wins.

| # | Task | Change |
|---|---|---|
| R1 | 3 | `StaffRoleRepository` extends Spring Data `Repository<StaffRole, Long>`, not `JpaRepository`, so it inherits no unscoped `findAll()`/`count()`. `StaffRoleRepositoryScopeTest` scans **all** public methods, inherited ones included. |
| R2 | 4, 6 | Add `security/PlatformAdminPrincipal(platformAdminId)` (authority `ROLE_PLATFORM_ADMIN`). Audit rows and `facility.verified_by` take the admin id from it. `TestAuthentication` gets a helper for it. A2's platform JWT filter builds this same record. |
| R3 | 4 | `AuthenticatedUser` already exists from A0: **modify** it. Drop the legacy `role` label, `authority()` and the 3-arg constructor (D12 removes `app_user.role`). `personId` and `staffTypes` are required (D9). |
| R4 | 6 | **D13:** onboarding always creates a new `person`; nothing is matched by email. The same human onboarded at two clinics is two persons until A4 resolves identity by national ID. A wrong split costs a missed cross-reference; a wrong merge would leak another person's grants. |
| R5 | 4 | Legacy `FacilityVerificationFilter` has no path allowlist. It checks whenever `TenantContext` holds a facility, which `TenantFilter` never binds on portal or platform paths. Port it as is. An admin of a PENDING facility can't get a token anyway (legacy login and invite acceptance refuse it, A2). |
| R6 | 1, 6 | Emails are stored lower-cased and trimmed (`app_user`, `person`, `platform_admin`). `app_user` and `platform_admin` get `CHECK (email = lower(email))`, so `UNIQUE`/`ON CONFLICT` can't be bypassed by case. |
| R7 | 2 | HMAC key = UTF-8 bytes of `NATIONAL_ID_PEPPER`; the minimum length is 32 characters. `NationalIdHasherTest` pins one known input/output pair. Hasher and cipher have no A1 caller; they're ported now because D9 changes the scheme, and A4 is their first caller. |
| R8 | 6 | A decision that updates zero rows is followed by an existence read: a missing facility is `404`, otherwise `409 FACILITY_STATE_CHANGED`. |
| R9 | 6 | `onboard_failureLeavesNothing` forces the failure with `@MockitoSpyBean` on the grant writer. |
| R10 | 7 | The last-admin check counts ACTIVE `ADMIN` grants whose `app_user` is active. `REJECTED` after a revoke means "revoked"; the migration comment says so. Cancelling a PENDING invite has no endpoint in A1 and becomes an A2 carry. |
| R11 | 6, 7 | Each new path goes into `AuthorizationCoverageTest` in the task that adds the endpoint, not in Task 8. |
| R12 | 5 | Changing `PLATFORM_ADMIN_PASSWORD` after the admin row exists does nothing; the seeder never updates. Documented on the seeder. |
| R13 | 1 | Revoke the A0 `UPDATE` grant on `platform_admin` (legacy grants `SELECT, INSERT` only); `facility` keeps `UPDATE`. |
| R14 | 1 | Legacy `UserService.invite` stores a placeholder hash. A1 follows the plan instead (nullable `password_hash` + CHECK). |

## Global Constraints

- Everything in the A0 plan's Global Constraints still holds.
- **Required secrets (A1 list):** the A0 list plus `PLATFORM_ADMIN_PASSWORD` (min 12, dev default rejected), with `NATIONAL_ID_PEPPER` raised to min 32 (D9).
- **Staff types:** `ADMIN`, `DOCTOR`, `NURSE`, `RECEPTIONIST` only (D12).
- **No JWT until A2.** Every A1 endpoint carries `@PreAuthorize` and sits behind its chain's `denyAll` default. Tests authenticate with a test-only `AuthenticatedUser` principal (`support/TestAuthentication`), never with a real token. A2 replaces this with the JWT filter, and these tests must keep passing unchanged.
- **Every state change is a transition**, and its precondition is checked in the same SQL statement that writes it: a conditional `UPDATE … WHERE status = :expected`, or a row lock. A repeated or concurrent call gets a fixed 409 code and writes nothing.
- **Logs and errors carry IDs only**, never an email, name or national ID.

## Review Focus

1. **Last admin under concurrency (STF-R5):** two admins revoking each other at the same moment must leave one ACTIVE admin, not zero. Test: `ClinicStaffRevokeConcurrencyIT.twoAdminsRevokingEachOther_leaveOneActive`.
2. **Facility decision races (STF-R11):** two platform admins deciding on the same PENDING facility. Exactly one decision and one audit row may land; the other call gets `409 FACILITY_STATE_CHANGED`. Test: `PlatformFacilityDecisionIT.concurrentDecisions_oneWins`.
3. **Verification gate (TEN-R9):** a request from a facility suspended *after* the caller authenticated is refused with `403 FACILITY_NOT_VERIFIED` on its next request. There's no cache in between. Test: `FacilityVerificationGateIT` (ported).
4. **Seeder race (ADR-002):** two instances starting at once both boot, and exactly one platform admin exists. The email is never logged. Test: `PlatformAdminSeederIT.twoConcurrentSeeds_oneRow_noEmailInLogs`.
5. **Cross-facility staff access:** a grant or user from another facility returns `404`, never `403` (TEN-R4, TEN-R8). Test: `ClinicStaffIT.anotherFacilitysGrant_is404`.

---

## File Structure (all under `src/main/java/com/carepath/` unless noted)

```
db/migration/V2__facility_staff.sql                       (src/main/resources)
domain/Person.java · domain/Department.java · domain/AppUser.java · domain/StaffRole.java
domain/StaffType.java · domain/StaffRoleStatus.java · domain/Facility.java · domain/PlatformAdmin.java
domain/PlatformAdminAuditLog.java
repository/PersonRepository.java · repository/DepartmentRepository.java (tenant-scoped)
repository/AppUserRepository.java (tenant-scoped) · repository/StaffRoleRepository.java (explicit clinicId/personId)
repository/FacilityRepository.java (UNSCOPED: facility is the tenant root, A0-CARRIES)
repository/PlatformAdminRepository.java · repository/PlatformAdminAuditLogRepository.java
security/NationalIdHasher.java (HMAC, D9) · security/NationalIdCipher.java · security/FacilityVerificationFilter.java
security/AuthenticatedUser.java (fields A2 needs: userId, personId, facilityId, staffTypes)
service/PersonIdentityService.java (create, mask) · service/PlatformAdminSeeder.java
service/PlatformAdminService.java (onboard, verify, reject, suspend) · service/PlatformAdminAuditWriter.java
service/ClinicStaffService.java (list, pending, revoke) · service/StaffProfileService.java · service/UserService.java (get)
service/ListCap.java · service/NotificationDispatcher.java · service/EmailNotifier.java · service/LoggingEmailNotifier.java
web/PlatformFacilityController.java · web/ClinicStaffController.java · web/UserController.java · web/StaffProfileController.java
web/dto/… (request/response records; no entities at the edge)
config/TenantConfig.java (register FacilityVerificationFilter) · config/RequiredSecretsEnvironmentPostProcessor.java (A1 list)
src/test/java/com/carepath/support/TestAuthentication.java
```

---

### Task 1: V2 migration (schema for §5 minus D11/D12)

**Files:**
- Create: `db/migration/V2__facility_staff.sql`
- Test: `migration/V2FacilityStaffIT.java`

**Interfaces:**
- Produces the legacy final shapes from checklist §4.4 and §5.4, minus the D12 columns. Copy definitions from the legacy migrations, not from memory.
  - `person`: `id`, `national_id_hash varchar(64)` (partial UNIQUE where not null, CHECK `~ '^[0-9a-f]{64}$'`), `national_id_masked`, `national_id_enc bytea`, `full_name NN`, `date_of_birth`, `gender`, `birth_governorate`, `phone`, `email`, `created_at`. `capacity_override` is **not** created (D3: minors are blocked, so guardianship isn't ported).
  - `department(id, facility_id NN FK, name NN)`.
  - `app_user`: `UNIQUE (facility_id, email)`, index `(person_id)`. **Change:** `password_hash` is nullable, with `CHECK (NOT active OR password_hash IS NOT NULL)`, so an invited user carries no placeholder hash. Check legacy `UserService.invite` first: if legacy stores a placeholder, follow this plan and note it in the commit.
  - `staff_role`: status `PENDING | ACTIVE | REJECTED`, `rejected_reason`, `ck_staff_role_doctor_specialty`, `ck_staff_role_rejected_reason`, `ux_staff_role_pending` and `ux_staff_role_active` partial unique indexes, indexes `(clinic_id, status)`, `(person_id)`, `(app_user_id) WHERE NOT NULL`. `staff_type` CHECK has the four types.
  - `platform_admin_audit_log` from §5.4, with its CHECKs. Its `action` CHECK also allows `ONBOARD` (D10), which needs both an admin and a facility, like the other decisions.
  - Conditional `carepath_app` grants: `SELECT, INSERT, UPDATE` on the mutable tables, and `SELECT, INSERT` only on `platform_admin_audit_log`. No `DELETE` anywhere.

- [ ] **Step 1:** Write `V2FacilityStaffIT` with these cases: `doctorWithoutSpecialtyIsRejected`, `rejectedRequiresReason`, `secondActiveGrantForSameRoleIsRejected`, `secondPendingGrantForSameRoleIsRejected`, `activeUserNeedsPasswordHash`, `staffTypeRejectsLabTechnician`, `nationalIdHashMustBeHex64`, `auditLogHasNoUpdate` (privilege check). Also generalise `appRoleHasNoDelete` to scan every table (A0 carry).
- [ ] **Step 2:** Run the test. Expect it to FAIL.
- [ ] **Step 3:** Write the migration.
- [ ] **Step 4:** Run the test. Expect it to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: V2 facility and staff schema`.

### Task 2: Person spine + national-ID crypto (ID-R4 as HMAC, ID-R5, ID-R6; D9)

**Files:**
- Create: `domain/Person.java`, `repository/PersonRepository.java`, `security/NationalIdHasher.java`, `security/NationalIdCipher.java`, `service/PersonIdentityService.java`
- Test: `security/NationalIdHasherTest` (5, ported, expected values recomputed for HMAC), `security/NationalIdCipherTest` (13, ported), `web/dto/NationalIdRedactedInToStringTest` (cut to A1's DTOs)

**Interfaces:**
- Produces:
  - `NationalIdHasher.hash(String)` returns lowercase hex HMAC-SHA256(`NATIONAL_ID_PEPPER`, `trim(id)`). **Change (D9)** from SHA-256(pepper ‖ id). Add a test that the result differs from the legacy SHA-256 form, so the change can't be reverted by accident.
  - `NationalIdCipher`: unchanged legacy AES-256-GCM, with `person_id` bound into the GCM associated data.
  - `PersonIdentityService.createWithoutNationalId(fullName, email)` (onboarding, D10) and `mask(...)`.
  - `findOrCreate`, `attachNationalId` and `NationalIdParser` stay in A4, because no A1 caller has a national ID.
  - `Person.toString()` never includes the hash, encrypted value or email.

- [ ] **Step 1:** Port the tests and adjust them. Add `NationalIdHasherTest.isHmacNotLegacySha256` and `RequiredSecretsEnvironmentPostProcessorTest.nationalIdPepperNeeds32`.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Port the classes, apply D9, and raise the pepper's minimum length.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: person spine with HMAC national-ID hash`.

### Task 3: Staff domain + repositories (TEN-R8 enforced)

**Files:**
- Create: `domain/Department.java`, `domain/AppUser.java`, `domain/StaffRole.java`, `domain/StaffType.java`, `domain/StaffRoleStatus.java`, `domain/Facility.java`, `domain/PlatformAdmin.java`, and the repositories in File Structure
- Test: `architecture/StaffRoleRepositoryScopeTest`, and `tenant/TenantIsolationIT` extended with `AppUser` and `Department`

**Interfaces:**
- Produces:
  - `AppUser` and `Department` extend `TenantScopedEntity`, and their repositories extend `TenantScopedRepository`.
  - `FacilityRepository` is **unscoped**. Facility is the tenant root, and both the verification gate and the platform realm read it with no tenant bound (A0 carry).
  - `StaffRoleRepository` is **not** tenant-scoped, because `staff_role` is read across facilities by person (A2 token derivation). **Change:** the TEN-R8 convention becomes a test. `StaffRoleRepositoryScopeTest` reflects over every declared query method and fails unless it takes a `clinicId` or a `personId` parameter, or is listed in an explicit allowlist with a comment.
  - Architecture rule from A0-CARRIES: no `EntityManager` injection outside `repository` and `tenant`. The rule also accepts `@Version` fields and getter-placed `@Id`.

- [ ] **Step 1:** Write the tests.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Port the entities and repositories.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: staff domain and repositories; staff_role scope rule as a test`.

### Task 4: Facility verification gate (TEN-R6, TEN-R9)

**Files:**
- Create: `security/FacilityVerificationFilter.java`, `security/AuthenticatedUser.java`. Modify: `config/TenantConfig.java`
- Test: `web/FacilityVerificationGateIT` (13, ported; cases that need login or refresh move to A2 and are listed in the commit body), `support/TestAuthentication.java`

**Interfaces:**
- Produces the legacy filter, registered in `TenantConfig` after `TenantFilter`:
  - It runs for any authenticated staff request.
  - It skips `/api/v1/portal/**` and `/api/v1/platform/**`.
  - It reads `facility.verification_status` by primary key on **every** request, with no cache, so a suspension takes effect on the next request.
  - A facility that isn't `VERIFIED` returns `403` with code `FACILITY_NOT_VERIFIED`.
- `AuthenticatedUser` is the principal A2's JWT filter will build. Its shape is decided here so A2 doesn't change it.

- [ ] **Step 1:** Write `TestAuthentication` and port the IT.
- [ ] **Step 2:** Run the IT. Expect it to FAIL.
- [ ] **Step 3:** Port the filter and register it.
- [ ] **Step 4:** Run the IT. Expect it to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: facility verification gate`.

### Task 5: Platform admin seeding (ADR-002 seeder race)

**Files:**
- Create: `service/PlatformAdminSeeder.java`. Modify: `config/RequiredSecretsEnvironmentPostProcessor.java`
- Test: `service/PlatformAdminSeederIT`, `config/RequiredSecretsEnvironmentPostProcessorTest` (A1 list; parameterise the per-secret min-length tests, A0 carry)

**Interfaces:**
- **Change:** the seeder inserts with `INSERT … ON CONFLICT (email) DO NOTHING` through `JdbcTemplate`, replacing legacy `count() > 0` followed by `save`. It logs `"platform admin seeded"` or `"platform admin present"` at INFO **without the email**. Password from `PLATFORM_ADMIN_PASSWORD`, hashed with the existing `PasswordEncoder`.
- Platform **login** (STF-R12) needs JWT and rate limiting, so it moves to A2.

- [ ] **Step 1:** Write `PlatformAdminSeederIT` with two cases. `twoConcurrentSeeds_oneRow_noEmailInLogs` runs two seeder runs on two threads with a latch, then asserts one row and that no captured log line contains the email. `restartIsANoOp`.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `fix: race-free platform admin seeding, no email in logs`.

### Task 6: Platform facility endpoints + one-call onboarding (STF-R11, D10)

**Files:**
- Create: `service/PlatformAdminService.java`, `service/PlatformAdminAuditWriter.java`, `web/PlatformFacilityController.java`, DTOs
- Test: `web/PlatformFacilityIT`, `web/PlatformFacilityDecisionIT`, `web/FacilityOnboardingIT`

**Interfaces:**
- Produces, all `PLATFORM_ADMIN`, platform chain, no tenant:
  - `GET /api/v1/platform/facilities` (legacy, list capped by `ListCap`, STF-R25).
  - `POST /api/v1/platform/facilities/{id}/verify|reject|suspend` (legacy). Each is one conditional `UPDATE facility … WHERE id = :id AND verification_status IN (:allowed)`, plus one `platform_admin_audit_log` row, in the same transaction. Allowed transitions: `PENDING → VERIFIED | REJECTED`, `VERIFIED → SUSPENDED`, `SUSPENDED → VERIFIED`. Read the legacy service and keep its set if it differs, noting any difference. Zero rows updated returns `409 FACILITY_STATE_CHANGED`. Unknown id returns `404`. A reject without a reason returns `422 VALIDATION_ERROR`, and the CHECK constraint backs it up.
  - **New (D10):** `POST /api/v1/platform/facilities` with `{type, name, address?, phone?, timezone?, firstAdmin: {fullName, email}}`. In one transaction it inserts the facility (`PENDING`) and the person (`createWithoutNationalId`). Inside `TenantScope.bind(facilityId)` it inserts the inactive `app_user` (no password) and the `PENDING` `ADMIN` `staff_role`. It writes one `ONBOARD` audit row. Returns `201` with the facility id and status, never the email. A2 hooks invite issuance onto grant creation; leave a single `onboarded(...)` call site for it.
- Repeats: re-onboarding the same email for a new facility is allowed, since email is unique per facility. A double-submit creates two facilities. The platform console is low-volume, so this is accepted rather than adding an idempotency key; record it in the commit body.

- [ ] **Step 1:** Write the ITs.
  - Onboarding: `onboard_createsAllFourRowsAtomically`, `onboard_failureLeavesNothing` (force the grant insert to fail and expect no facility row), `onboard_isAudited`, `onboard_responseCarriesNoEmail`.
  - Decisions: `verify_fromPending`, `reject_requiresReason`, `suspend_onlyFromVerified`, `decision_isAuditedOnce`, `concurrentDecisions_oneWins`.
  - `nonPlatformCaller_is403`.
- [ ] **Step 2:** Run the ITs. Expect them to FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the ITs. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: platform facility decisions and one-call clinic onboarding`.

### Task 7: Clinic staff roster + revoke (STF-R3, R5, R7, R10, R25; D11)

**Files:**
- Create: `service/ClinicStaffService.java`, `service/UserService.java`, `service/StaffProfileService.java`, `service/ListCap.java`, `service/NotificationDispatcher.java`, `service/EmailNotifier.java`, `service/LoggingEmailNotifier.java`, the controllers and DTOs
- Test: `web/ClinicStaffIT` (from `StaffJoinFlowIT`'s in-scope cases), `web/ClinicStaffRevokeConcurrencyIT`, `service/ListCapTest` (3), `service/NotificationDispatcherTest` (5)

**Interfaces:**
- Produces, all with the tenant from the principal:
  - `GET /api/v1/clinic/staff`: ADMIN.
  - `GET /api/v1/clinic/staff/pending`: ADMIN. Lists invites that haven't been accepted yet (D11).
  - `POST /api/v1/clinic/staff/{roleId}/revoke`: ADMIN, takes `{reason}`.
  - `GET /api/v1/users/{id}`: authenticated, tenant-filtered, so another facility's user returns 404.
  - `GET /api/v1/staff/{staffRoleId}/profile`: ADMIN, DOCTOR, NURSE, RECEPTIONIST. Its visit and diagnosis exclusions (STF-R8) are tested in A5, once visits exist.
- **Not ported (D11):** `approve` and `reject`, and their `StaffJoinFlowIT` cases.
- **Change (revoke):** lock the facility row with `SELECT … FOR UPDATE` before checking that another admin remains, then set the grant `ACTIVE → REJECTED` with a conditional `UPDATE … WHERE status = 'ACTIVE'`. Concurrent revokes in one facility serialise on that lock. A grant that isn't active returns `409 STAFF_ROLE_NOT_ACTIVE`. Revoking the last admin returns `409 LAST_ADMIN`. A grant from another facility returns `404`.
- The revocation email goes out through `NotificationDispatcher.afterCommit`, so a failed email can never undo a revoke (STF-R7).
- The audit of the acting admin's grant (STF-R6) needs `access_log` and moves to A3.

- [ ] **Step 1:** Write the tests.
  - `ClinicStaffIT`: `roster_onlyOwnFacility`, `pending_listsUnacceptedInvites`, `revoke_activeToRejected_withReason`, `revoke_lastAdmin_is409`, `revoke_twice_is409`, `anotherFacilitysGrant_is404`, `doctorCallingRevoke_is403`.
  - `ClinicStaffRevokeConcurrencyIT.twoAdminsRevokingEachOther_leaveOneActive`: two threads and a latch, run 20 times.
- [ ] **Step 2:** Run the tests. Expect them to FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run the tests. Expect them to PASS. Then run `mvn -B verify` and expect it to be green.
- [ ] **Step 5:** Commit `feat: clinic staff roster and race-free revoke`.

### Task 8: A0 carries for A1 + security surface

**Files:** as each item needs.

- [ ] **Step 1:** Restore the `AuthorizationCoverageTest` and `DenyByDefaultSecurityTest` cases cut in A0 for A1's endpoints, and add every new path to the coverage table.
- [ ] **Step 2:** Clear the A1 smaller follow-ups in `A0-CARRIES.md`:
  - revisit the `platform_admin` UPDATE grant;
  - fix the `MissingSecretException` javadoc;
  - decide on `ErrorResponse.of(...)`;
  - document that `getReferenceById` is eager.
- [ ] **Step 3:** Run `mvn -B verify`. Expect it to be green.
- [ ] **Step 4:** Commit `chore: A1 security coverage and A0 carries`.

---

## Done criteria for A1

- CI (`mvn -B verify`) is green.
- These are ticked in `PORT-CHECKLIST.md`:
  - STF-R3, R5, R7, R10, R11, R25.
  - TEN-R6, R8 (as a test), R9.
  - ID-R4 (as HMAC), ID-R5, ID-R6.
  - The ADR-002 seeder-race row.
- These are struck through as not ported (D11): STF-R4 and the approve/reject endpoints.
- Unknowns #5, #13, #14 (A1 tables) and #15 are marked closed in `PORT-CHECKLIST.md` §13, pointing to D9–D12.
- These are deferred:
  - STF-R1 (invite), STF-R12 (platform login), AUTH-R15 (accept activates the grant): A2.
  - STF-R6 (staff action audit): A3.
  - ID-R1…R3, R7, R8 (parser, `findOrCreate`, `attachNationalId`): A4.
  - STF-R8 (profile exclusions): A5.
  - STF-R13…R23 (doctor credential): A10.
  - `/me/profile` (STF-R9): A4, since it reads records across facilities.
  - `facility_license` (STF-R24): no service has ever used it, so it waits until one does.
