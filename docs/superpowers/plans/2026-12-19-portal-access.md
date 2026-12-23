# Portal access and sign-in (A7, PR 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A clinic desk checks a patient's ID card and gives them portal access; the patient sets a password from a one-time link and signs in to a portal home.

**Architecture:** A new package `com.carepath.portal` holds the account, its per-clinic links, setup tokens and sessions. The desk action calls the existing `IdentityVerificationService.verifyAtClinic`, then links an account the patient confirmed or issues a setup link; finishing setup links the issuing clinic and unlinks every other. The patient realm copies the platform-operator realm (own JWT realm, refresh table, cookie, chain filters) as it stands today.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, Testcontainers, MockMvc; React + TypeScript + Vite + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-19-portal-design.md` (this plan is its "PR 1"; visits in the portal are PR 2, a separate plan).

## Global Constraints

- No national ID in any column, log, URL, response or `toString`. Request DTOs carrying one redact it in `toString`.
- Another clinic's patient answers 404, never 403.
- Every endpoint is named in `AuthorizationCoverageTest`: `@PreAuthorize`, or `PUBLIC_ENDPOINTS` plus a `permitAll` matcher.
- Request bodies are DTOs with `@Valid` and size limits.
- Flyway migrations are never edited once merged. New one here: `V12__patient_portal.sql`.
- New tables and sequences get the conditional `carepath_app` grants (SELECT, INSERT, UPDATE; no DELETE).
- Setup links: 72 hours (`carepath.security.invite-ttl`), single use, only the SHA-256 stored, returned once with `Cache-Control: no-store`, never logged.
- A setup link from one clinic never opens another clinic's visits (spec amendment, 2026-12-23).
- Patient session: refresh idle 14 days, cap 30 days, both configurable.
- Cookie `carepath_portal_refresh`, path `/api/v1/portal/auth`, HttpOnly, Secure, SameSite=Strict.
- Screen copy in both `ar` and `en`; CSP `'self'` only.
- After each task that adds or changes an endpoint, regenerate the contract: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

## Review Focus

1. A patient registered by **passport**: the desk action must refuse and must not attach a national ID to them (`verifyAtClinic` would, for a person with no fingerprint). Test in Task 2.
2. Two clinics give access **at the same moment** to a person with no account: one account, one open setup token, no 500. Test in Task 2.
3. A setup link opened **twice at once**, or opened after a newer link was issued: exactly one password is set, and the loser sees the "ask the desk for a new one" error. Test in Task 4.
4. A patient types an email that **another patient account** uses, in a different letter case: `PORTAL_EMAIL_TAKEN`, and the setup token stays usable. Test in Task 4.
5. A clinic removes access and later **gives it again**: a new link row, the clinic is back in `/portal/me`, and the patient's password still works. Test in Task 5.

---

### Task 1: Tables, entities, repositories

**Files:**
- Create: `src/main/resources/db/migration/V12__patient_portal.sql`
- Create: `src/main/java/com/carepath/portal/PatientAccount.java`, `PatientAccountStatus.java`, `PatientAccountLink.java`, `PatientSetupToken.java`, `PatientRefreshToken.java`
- Create: `src/main/java/com/carepath/portal/PatientAccountRepository.java`, `PatientAccountLinkRepository.java`, `PatientSetupTokenRepository.java`, `PatientRefreshTokenRepository.java`
- Test: `src/test/java/com/carepath/migration/V12PatientPortalIT.java`

**Interfaces:**
- Produces tables:
  - `patient_account(id, person_id NOT NULL UNIQUE → person, email VARCHAR(255), password_hash VARCHAR(100), status VARCHAR(20) CHECK IN ('PENDING_SETUP','ACTIVE'), created_at, activated_at)`; `ck_patient_account_email_lower`; unique index `ux_patient_account_email` on `email` where not null; `ck_patient_account_active` = ACTIVE ⇒ email, password_hash and activated_at all not null.
  - `patient_account_link(id, patient_account_id → patient_account, patient_id → patient, facility_id → facility, linked_by_staff_role_id → staff_role, linked_at, unlinked_at, unlinked_by_staff_role_id, unlink_reason VARCHAR(500))`; unique index `ux_patient_account_link_active` on `patient_id` where `unlinked_at IS NULL`; index on `patient_account_id`; CHECK that `unlinked_at` and `unlink_reason` are both null or both set, and that `unlinked_by_staff_role_id` is null while `unlinked_at` is (it stays null when a setup did the unlinking).
  - `patient_setup_token(id, patient_account_id, patient_id → patient, facility_id, created_by_staff_role_id, token_hash VARCHAR(64) UNIQUE, expires_at, used_at, superseded_at, created_at)`; unique index `ux_patient_setup_token_open` on `patient_account_id` where `used_at IS NULL AND superseded_at IS NULL`.
  - `patient_refresh_token`: the columns of `platform_refresh_token` (V9) with `patient_account_id` in place of `platform_admin_id`.
- Produces repository methods used later:
  - `PatientAccountRepository`: `int insertIfAbsent(long personId)` (native `INSERT … ON CONFLICT (person_id) DO NOTHING`; a caught unique violation would leave the Postgres transaction aborted), `Optional<PatientAccount> findByPersonId(long)`, `Optional<PatientAccount> findByEmail(String)`, `void lock(long accountId)` (a transaction-scoped advisory lock, as `PlatformAdminRepository.lockRefreshes`, with its own lock namespace).
  - `PatientAccountLinkRepository`: `Optional<PatientAccountLink> findByPatientIdAndUnlinkedAtIsNull(long)`, `List<PatientAccountLink> findByPatientAccountIdAndUnlinkedAtIsNull(long)`.
  - `PatientSetupTokenRepository`: `findByTokenHash(String)`, `int supersedeOpen(long accountId, OffsetDateTime now)`, `int claim(long id, OffsetDateTime now)` (conditional UPDATE: not used, not superseded, not expired), and `Optional<PatientSetupToken> findByPatientAccountIdAndUsedAtIsNullAndSupersededAtIsNull(long)`.
  - `PatientRefreshTokenRepository`: the methods of `PlatformRefreshTokenRepository`, with `revokeAllForAccount(long accountId, OffsetDateTime now, String reason)`.

These entities are not tenant-scoped (a person belongs to no clinic), like `IdentityVerification`. Check `TenantArchitectureTest` for the rule that covers them and follow it.

- [ ] **Step 1: Write the failing tests** in `V12PatientPortalIT` (setup as `V11VisitsIT`):
  - `onePersonHasAtMostOneAccount`: a second `patient_account` for the same person violates the unique constraint.
  - `anActiveAccountNeedsEmailPasswordAndDate`: inserting ACTIVE with a null `password_hash` violates `ck_patient_account_active`.
  - `emailIsUniqueAcrossAccounts_andLowerCase`: a duplicate email fails; `A@x.com` fails the lower-case check.
  - `aPatientHasOneActiveLink_butMayBeLinkedAgainAfterUnlinking`: a second active link fails; after setting the unlink columns, a new link succeeds.
  - `anAccountHasOneOpenSetupToken`: a second open token fails; after `superseded_at` is set, a new one succeeds.
- [ ] **Step 2: Run them**

  Run: `mvn -q -B -Dit.test=V12PatientPortalIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`
  Expected: FAIL, `relation "patient_account" does not exist`.
- [ ] **Step 3: Write the migration, entities and repositories** as specified above, with a header comment in the V9 style (what, which rules POR-1/3/4/7, why no DELETE).
- [ ] **Step 4: Run** `-Dit.test='V12PatientPortalIT,AppRoleGrantsIT'` with the same command. Expected: PASS. Then `mvn -q test`. Expected: PASS (architecture tests included).
- [ ] **Step 5: Commit** `feat(portal): patient account, link, setup token and session tables`

### Task 2: Desk action: check the card and give access

**Files:**
- Create: `src/main/java/com/carepath/portal/PortalAccessService.java`
- Create: `src/main/java/com/carepath/web/PortalAccessController.java`
- Create: `src/main/java/com/carepath/web/dto/PortalAccessResponse.java`, `GivePortalAccessRequest.java`, `GivePortalAccessResponse.java`
- Modify: `src/main/java/com/carepath/audit/AuditAction.java` (`LINK_PATIENT_ACCOUNT`, `UNLINK_PATIENT_ACCOUNT`), `src/main/java/com/carepath/service/DomainError.java`
- Modify: `docs/api/contract.txt` (regenerated)
- Test: `src/test/java/com/carepath/web/PortalAccessIT.java`

**Interfaces:**
- Consumes: Task 1; `IdentityVerificationService.verifyAtClinic(long personId, String nationalId, long facilityId, long staffRoleId)`, `.status(long personId)`; `CurrentStaff`; the clinic-scoped patient lookup `PatientController` uses (404 for another clinic).
- Produces:
  - `PortalAccessService.status(long patientId): PortalAccessResponse`
  - `PortalAccessService.give(long patientId, String nationalId, AccountChoice choice): GivePortalAccessResponse`; `enum AccountChoice { LINK_EXISTING, NEW_SETUP_LINK }`, nullable.
  - `PortalAccessResponse(boolean identityVerified, OffsetDateTime identityVerifiedAt, String identityVerifiedClinic, String access, OffsetDateTime setupLinkExpiresAt)`; `access` is `NONE`, `SETUP_LINK_GIVEN` or `LINKED`, for this clinic only. An open link stays `SETUP_LINK_GIVEN` after it expires.
  - `GivePortalAccessRequest(@NotBlank @Size(max = 20) String nationalId, AccountChoice accountChoice)`, redacting `toString`.
  - `GivePortalAccessResponse(String outcome, String setupLink, OffsetDateTime expiresAt, String maskedEmail)`; `outcome` is `LINKED`, `SETUP_LINK` or `CONFIRM_ACCOUNT`; `toString` redacts `setupLink` and `maskedEmail`.
  - Mask: the first character, `•••`, then `@` and the domain (`mona@gmail.com` → `m•••@gmail.com`).
  - Error: `PORTAL_NEEDS_NATIONAL_ID` (409, "Portal access needs a patient registered with a national ID").
  - Setup URL: `{app base URL}/portal/setup#token=<raw>`.

Behaviour of `give`, in one transaction (a failed check's own row survives, because `IdentityVerificationRecorder` writes it in a new transaction):
1. Load the patient in this clinic (404 otherwise). Passport patient → `PORTAL_NEEDS_NATIONAL_ID` before any check.
2. `verifyAtClinic`. A failure propagates; nothing is created.
3. `insertIfAbsent`, read the account, then `lock` it, and re-read it after the lock.
4. Decide:

| Account | Linked here | Choice | Result |
|---|---|---|---|
| `PENDING_SETUP` | – | any | setup link |
| `ACTIVE` | yes | any | setup link |
| `ACTIVE` | no | none | `CONFIRM_ACCOUNT` with the masked email; nothing linked or issued |
| `ACTIVE` | no | `LINK_EXISTING` | link this clinic, `LINKED` |
| `ACTIVE` | no | `NEW_SETUP_LINK` | setup link; **no link yet** |

Issuing a setup link supersedes the account's open token, whichever clinic issued it, and never creates a `patient_account_link`: Task 4's setup does. Write `LINK_PATIENT_ACCOUNT` for `LINKED` and `SETUP_LINK`, not for `CONFIRM_ACCOUNT`.

- [ ] **Step 1: Write the failing tests** in `PortalAccessIT` (setup as `VisitRecordIT`; register the patient by national ID through `PatientFixtures.register`; make an account ACTIVE by SQL where a test needs one):
  - `status_forANewPatient_saysNoAccess`: 200, `access` = `NONE`, `identity_verified` false.
  - `give_withTheRightCard_verifiesAndReturnsASetupLinkOnce`: 200, `outcome` = `SETUP_LINK`, `setup_link` contains `/portal/setup#token=`, `Cache-Control` contains `no-store`; status afterwards is `SETUP_LINK_GIVEN` with `identity_verified` true; the stored `token_hash` is not the raw token; no `patient_account_link` row; one `LINK_PATIENT_ACCOUNT` access-log row.
  - `give_withAnotherCard_is409_andCreatesNothing`: `NATIONAL_ID_MISMATCH`; no `patient_account` row; a MISMATCH `identity_verification` row exists.
  - `give_again_supersedesTheFirstLink`: the first token row has `superseded_at`, the second is open.
  - `give_forAnActiveAccountElsewhere_asksToConfirm_andLinksNothing`: `CONFIRM_ACCOUNT`, `masked_email` = `m•••@gmail.com`, no link row at B, no token, no audit row.
  - `give_linkExisting_linksThisClinic`: `LINKED`, `setup_link` null, links at A and B, one account.
  - `give_newSetupLink_forAnActiveAccountElsewhere_doesNotLinkYet`: `SETUP_LINK`, no link row at B, A's link still active.
  - `status_doesNotRevealAnAccountAtAnotherClinic`: an ACTIVE account linked at A only → status at B is `NONE`.
  - `give_forAPassportPatient_is409_andTouchesNothing`: `PORTAL_NEEDS_NATIONAL_ID`; the person's `national_id_hash` stays null (Review Focus 1).
  - `give_atTwoClinicsAtOnce_makesOneAccountAndOneOpenLink`: two threads, clinics A and B, same person; both 200; one account, one open token (Review Focus 2). Setup as `ClinicStaffRevokeConcurrencyIT`.
  - `give_byADoctorOrANurse_is403`, `give_forAnotherClinicsPatient_is404`, `status_forAnotherClinicsPatient_is404`.
  - `neitherTheCardNorTheLinkIsLogged`: capture output as `ValidationFailureLeakIT` does; neither the national ID nor the raw token appears.
- [ ] **Step 2: Run** `-Dit.test=PortalAccessIT`. Expected: FAIL (404, no such route).
- [ ] **Step 3: Implement** the service and controller:
  - `GET /api/v1/patients/{id}/portal-access`: the same roles as `GET /api/v1/patients/{id}`.
  - `POST /api/v1/patients/{id}/portal-access`: `hasAnyRole('RECEPTIONIST','ADMIN')`, no-store.
  - `identityVerifiedClinic` comes from the verification row's facility; null when not verified.
- [ ] **Step 4: Run** `-Dit.test=PortalAccessIT`, then regenerate the contract and run `mvn -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): the desk checks the card and gives portal access`

### Task 3: Removing access

**Files:**
- Modify: `src/main/java/com/carepath/portal/PortalAccessService.java`, `src/main/java/com/carepath/web/PortalAccessController.java`, `src/main/java/com/carepath/service/DomainError.java`, `docs/api/contract.txt`
- Create: `src/main/java/com/carepath/web/dto/RemovePortalAccessRequest.java`
- Test: `src/test/java/com/carepath/web/PortalAccessIT.java`

**Interfaces:**
- Produces: `PortalAccessService.remove(long patientId, String reason): PortalAccessResponse`; `RemovePortalAccessRequest(@NotBlank @Size(max = 500) String reason)`; error `PORTAL_NOT_LINKED` (404, "This patient has no portal access at this clinic").
- Route: `POST /api/v1/patients/{id}/portal-access/unlink`, ADMIN only.

- [ ] **Step 1: Write the failing tests** in `PortalAccessIT`:
  - `remove_unlinksThisClinicOnly_andAuditsIt`: linked at A and B; remove at A → 200, `access` = `NONE`; A's link has `unlinked_at`, the admin's staff role and the reason; B's link is still active; one `UNLINK_PATIENT_ACCOUNT` audit row.
  - `remove_cancelsThisClinicsOpenSetupLink`: only a setup link was given → 200, the token has `superseded_at`. With an open token from clinic B, removing at A leaves B's token open.
  - `remove_whenNothingWasGiven_is404_PORTAL_NOT_LINKED`, `remove_byReception_is403`, `remove_withoutAReason_is400`, `remove_forAnotherClinicsPatient_is404`.
- [ ] **Step 2: Run** `-Dit.test=PortalAccessIT`. Expected: the new tests FAIL (404 with no body code, or 405).
- [ ] **Step 3: Implement** `remove` under the account lock: one conditional UPDATE of this patient's active link and one that supersedes this patient's open token (zero rows from both → `PORTAL_NOT_LINKED`).
- [ ] **Step 4: Run** the IT, regenerate the contract, `mvn -q test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): an administrator removes a clinic's portal access`

### Task 4: The patient realm: setup, sign-in, refresh, sign-out

**Files:**
- Modify: `src/main/java/com/carepath/security/JwtService.java`, `ParsedToken.java`, `JwtAuthenticationFilter.java`, `SessionRevalidator.java`, `SecurityConfig.java` (portal chain), `RateLimitPolicy.java`, `TurnstileFilter.java`, `CarePathSecurityProperties.java`; `src/main/java/com/carepath/cache/SessionStateCache.java`; `src/main/java/com/carepath/service/LoginAttemptService.java`; `src/main/resources/application.yml`
- Create: `src/main/java/com/carepath/security/PatientPrincipal.java`, `PatientRefreshCookie.java`
- Create: `src/main/java/com/carepath/portal/PatientSessionService.java`, `PatientAuthService.java`
- Create: `src/main/java/com/carepath/web/PortalAuthController.java`, `src/main/java/com/carepath/web/dto/PortalSetupRequest.java`, `PortalLoginRequest.java`, `PortalAuthResponse.java`
- Modify: `src/main/java/com/carepath/service/DomainError.java`, `docs/api/contract.txt`
- Test: `src/test/java/com/carepath/web/PortalAuthIT.java` (new); additions to `JwtServiceTest`, `JwtRealmIsolationIT`, `LoginFailureUniformityIT`, `RateLimitIT`, `TurnstileChainWiringTest`, `AuthorizationCoverageTest`

**Interfaces:**
- Consumes: Task 1 repositories; the setup token made by Task 2.
- Produces:
  - `JwtService.Realm.PATIENT("PATIENT", "patient-1", "carepath-patient")`; `String issuePatient(long accountId)`; `ParsedToken.Patient(PatientPrincipal patient)`.
  - `PatientPrincipal(Long patientAccountId)` with authority `ROLE_PATIENT`.
  - `PatientSessionService`: `issue(long accountId, OffsetDateTime sessionStartedAt)`, `refresh(String raw)`, `revoke(String raw)`, `revokeAll(long accountId, String reason)`. Same algorithm as `PlatformSessionService` (advisory lock, conditional claim, replay revokes all), without the platform audit rows. Settings: `carepath.security.patient.refresh-idle` = `14d`, `carepath.security.patient.session-max` = `30d`.
  - `PatientAuthService.setup(String rawToken, String email, String password)` and `login(String email, String password)`, both returning the issued session.
  - `PortalSetupRequest(token ≤ 200, @Email email ≤ 255, @Size(min = 8, max = 72) @BcryptPassword password)`, `PortalLoginRequest(email, password)`; both redact token and password in `toString`. `PortalAuthResponse(String token, long expiresIn)`.
  - Public routes: `POST /api/v1/portal/auth/{setup,login,refresh,logout}`.
  - Errors: `PORTAL_SETUP_INVALID` (400, "This setup link is invalid or has expired"), `PORTAL_EMAIL_TAKEN` (409, "This email is already used by another portal account").

Decisions:
- `setup`: read the token row, `lock` the account, then check the email against other accounts, then `claim` the token (0 rows → `PORTAL_SETUP_INVALID`), then set the email (`PersonIdentityService.normalizeEmail`), password, ACTIVE and `activated_at` (kept if already set), then `revokeAll(accountId, "password set from a desk link")`, then unlink every active link except the token's patient (`unlinked_by` null, reason "new setup link from another clinic"), then link the token's patient if it isn't linked, then issue a session. A taken email throws before the claim, so the token stays usable. A `DataIntegrityViolationException` on `ux_patient_account_email` becomes `PORTAL_EMAIL_TAKEN`; the whole transaction rolls back, claim included.
- `login`: follows `PlatformAuthService.login` (lockout, dummy BCrypt for an unknown email and for `PENDING_SETUP`, uniform `INVALID_CREDENTIALS`), without the platform audit. Lockout key: `LoginAttemptService.patientKey(email)` = HMAC of `lockout:PATIENT:<email>`.
- Portal chain: the platform chain's filters in the same order (JWT for `Realm.PATIENT`, session revalidation, rate limit, Turnstile). Replace the commented-out A0/A7 blocks with the four named `permitAll` matchers and a comment saying what the setup route admits.
- Revalidation: the account exists and is ACTIVE, cached with `SessionStateCache.patientAccountKey(long)`.
- Rate limits: `portal-login-ip`, `portal-login-account` (new `KeyKind.PATIENT_ACCOUNT`, `RateLimitKeys.Realm.PATIENT`), `portal-setup-ip` (the accept-invite bucket settings), `portal-refresh-ip` and `portal-logout-ip` (refresh settings, fail open). `Map.of` stops at ten entries, so use `Map.ofEntries`.
- Turnstile actions: `/api/v1/portal/auth/login` → `portal-login`, `/api/v1/portal/auth/setup` → `portal-setup`.

- [ ] **Step 1: Write the failing tests.**
  - `JwtServiceTest.aPatientToken_parsesToItsAccount`, and `aPatientToken_signedWithTheStaffKey_isRefused` in the style of the existing realm tests.
  - `PortalAuthIT` (the setup link comes from `POST …/portal-access`):
    - `setup_setsThePassword_signsIn_andUsesTheLinkUp`: 200 with a token and a `Set-Cookie` naming `carepath_portal_refresh`, `Path=/api/v1/portal/auth`, HttpOnly, Secure, SameSite=Strict; a second call with the same token → 400 `PORTAL_SETUP_INVALID`.
    - `setup_withAnExpiredOrSupersededLink_is400`.
    - `setup_withTheSameLinkTwiceAtOnce_setsOnePassword`: two threads with different passwords; one 200 and one 400; only the winner's password signs in (Review Focus 3).
    - `setup_withATakenEmailInAnotherCase_is409_andTheLinkStillWorks`: `PORTAL_EMAIL_TAKEN`, then 200 with a free email (Review Focus 4).
    - `setup_again_changesThePassword_andEndsOldSessions`: the old password gets 401, the old refresh cookie gets 401.
    - `setup_linksTheIssuingClinic`: no link row before, one active link after, `linked_by_staff_role_id` is the token's creator.
    - `setup_fromAnotherClinicsLink_unlinksTheFirstClinic`: an account linked at A; B gives `NEW_SETUP_LINK`; after setup only B's link is active and A's row has the reason. A desk must never open another clinic's visits.
    - `setup_afterTheClinicRemovedAccess_is400`.
    - `login_afterSetup_works`, `login_beforeSetup_is401`.
    - `refresh_rotates_andAReplayEndsTheSession`, `logout_endsTheSession`, following `PlatformRefreshCookieIT`.
  - `LoginFailureUniformityIT.portalLogin_unknownEmail_wrongPassword_andUnfinishedSetup_lookTheSame`.
  - `JwtRealmIsolationIT`: a patient token on a staff route and on a platform route is refused; a staff and a platform token on `GET /api/v1/portal/me` are refused (match the statuses the class asserts today for crossed realms).
  - `RateLimitIT.portalLogin_isRateLimited`; `TurnstileChainWiringTest` covers the two portal actions; add the four routes to `PUBLIC_ENDPOINTS`.
- [ ] **Step 2: Run** `mvn -q -Dtest='JwtServiceTest,TurnstileChainWiringTest,AuthorizationCoverageTest' test` and `-Dit.test='PortalAuthIT,JwtRealmIsolationIT,LoginFailureUniformityIT,RateLimitIT'`. Expected: FAIL (does not compile, then 404 on the new routes).
- [ ] **Step 3: Implement** in this order: realm and principal, chain and filters, session service, auth service, controller.
- [ ] **Step 4: Run** both commands again, regenerate the contract, then `mvn -q test`. Expected: PASS. The `/portal/me` isolation cases may only pass after Task 5; if so, move them there and say so in the ledger.
- [ ] **Step 5: Commit** `feat(portal): patients set a password from the desk link and sign in`

### Task 5: Portal home data

**Files:**
- Create: `src/main/java/com/carepath/portal/PortalProfileService.java`, `src/main/java/com/carepath/web/PortalController.java`, `src/main/java/com/carepath/web/dto/PortalProfileResponse.java`
- Modify: `docs/api/contract.txt`
- Test: `src/test/java/com/carepath/web/PortalProfileIT.java`

**Interfaces:**
- Produces: `GET /api/v1/portal/me` (`hasRole('PATIENT')`) → `PortalProfileResponse(String fullName, String email, boolean identityVerified, OffsetDateTime identityVerifiedAt, String identityVerifiedClinic, List<LinkedClinic> clinics)`, `LinkedClinic(long id, String name)`, clinics sorted by name.

The portal has no tenant, and tenant-scoped repositories fail closed without one. Read through the account's active links and non-scoped repositories (`FacilityRepository`, `PersonRepository`); don't bind a tenant.

- [ ] **Step 1: Write the failing tests** in `PortalProfileIT`:
  - `me_showsTheIdentityLineAndTheLinkedClinics`: linked at A and B → both names, `identity_verified` true, the clinic of the newest check; the body contains no national ID.
  - `me_afterAccessIsRemovedAndGivenAgain_listsTheClinicAgain`: remove at A → A is gone; give again at A with `LINK_EXISTING` → A is back; the original password still signs in (Review Focus 5).
  - `me_withNoActiveLink_is200_withNoClinics`.
  - `me_withoutAToken_is401`.
- [ ] **Step 2: Run** `-Dit.test=PortalProfileIT`. Expected: FAIL (404).
- [ ] **Step 3: Implement** with one query for the clinic names (no query per link).
- [ ] **Step 4: Run** the IT, regenerate the contract, `mvn -q verify`. Expected: PASS, whole suite.
- [ ] **Step 5: Commit** `feat(portal): the portal home shows the identity check and linked clinics`

### Task 6: Portal access on the patient file

**Files:**
- Create: `frontend/src/api/portalAccess.ts`, `frontend/src/screens/patients/PortalAccessPanel.tsx`, `GiveAccessDialog.tsx`, `RemoveAccessDialog.tsx`
- Modify: `frontend/src/screens/patients/PatientFile.tsx` (render `<PortalAccessPanel patientId={p.id} />` between the details panel and `<VisitsPanel>`), `frontend/src/i18n/messages.ts`, `frontend/src/styles/admin.css`
- Test: `frontend/src/api/portalAccess.test.ts`, `frontend/src/screens/patients/portalAccess.test.tsx`

**Interfaces:**
- Produces: `portalAccessApi.status(patientId)`, `.give(patientId, nationalId, accountChoice?)`, `.remove(patientId, reason)`, through `request` and `staffAuth` as `visitsApi` does. Types mirror the DTOs in camelCase as the sibling modules do.
- i18n keys under `patients.portal.*`. English copy, with Arabic in the register of the neighbouring keys:
  - title "Portal access"; badge "ID verified · {clinic} · {date}" / "ID not verified"
  - states "No portal access" / "Setup link given, not used yet. It expires {date}." / "The setup link expired on {date}." / "Portal access active"
  - confirm "This patient already has a portal account: {email}. Is this their email?" with "Yes, link it" and "No, or password forgotten"
  - warning on a new link for an existing account "Using this link disconnects the patient's other clinics until each links them again."
  - buttons "Give portal access", "New setup link", "Remove portal access"
  - card field "Type the number on the patient's ID card"
  - link shown "Give this link to the patient. It works once, for 72 hours, and won't be shown again." with "Copy link"
  - linked "Linked. The patient will now see visits from this clinic."
  - errors for `NATIONAL_ID_MISMATCH`, `NATIONAL_ID_IN_USE`, `NATIONAL_ID_INVALID`, `IDENTITY_CHECK_RATE_LIMITED`, `PORTAL_NEEDS_NATIONAL_ID`

- [ ] **Step 1: Write the failing tests:**
  - `portalAccess.test.ts`: each call sends the right method, path and body.
  - `portalAccess.test.tsx` (`renderAt`, `afterEach(() => vi.restoreAllMocks())`):
    - reception gives access: types the number, sees the link once with "Copy link"; after closing, the link is not in the document and the panel shows the waiting state.
    - an existing account elsewhere: the dialog shows the masked email; "Yes, link it" sends `LINK_EXISTING` and shows "Linked." with no link; "No, or password forgotten" sends `NEW_SETUP_LINK` and shows the link with the warning.
    - a mismatch shows its message and keeps the dialog open.
    - a doctor sees the badge and state but no buttons; reception doesn't see "Remove portal access"; an admin does, and an empty reason sends nothing.
    - the national ID field is empty when the dialog is reopened, and the number never appears in the URL.
    - Arabic renders the title and the badge.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/api/portalAccess.test.ts src/screens/patients/portalAccess.test.tsx`. Expected: FAIL (module not found).
- [ ] **Step 3: Implement.** Dialogs use `components/admin/Dialog`. The card field is `type="text" inputMode="numeric" autoComplete="off" dir="ltr"`. The link lives only in the dialog's state. Clinic names go in their own `<bdi>`.
- [ ] **Step 4: Run** `npm test && npm run typecheck`. Expected: PASS. Existing patient tests need a `/portal-access` handler in their stubs.
- [ ] **Step 5: Commit** `feat(portal): reception gives portal access from the patient file`

### Task 7: The patient's pages

**Files:**
- Create: `frontend/src/api/portal.ts`, `frontend/src/state/portalSession.tsx`, `frontend/src/screens/portal/PortalSetup.tsx`, `PortalLogin.tsx`, `PortalHome.tsx`, `PortalLayout.tsx`
- Modify: `frontend/src/App.tsx` (routes `/portal/setup`, `/portal/login`, `/portal`, in live and mock builds), `frontend/src/i18n/messages.ts`, styles
- Test: `frontend/src/api/portal.test.ts`, `frontend/src/screens/portal/portal.test.tsx`

**Interfaces:**
- Consumes: Tasks 4 and 5 endpoints; `readInviteToken` from `screens/staff/AcceptInvite.tsx` (move it to a shared module if importing it pulls the staff screen into the portal).
- Produces: `portalApi` with `login`, `setup`, `refresh`, `logout`, `me`, `hasSession`, `signOut`, shaped like `platformApi` (token in memory only, single-flight refresh, tab lock `carepath-portal-refresh`); `PortalSessionProvider` and `usePortalSession`.

- [ ] **Step 1: Write the failing tests:**
  - `portal.test.ts`: a 401 on `me` refreshes once and retries; a refused refresh clears the token.
  - `portal.test.tsx`:
    - setup reads the token from the fragment, removes it from the address bar, refuses two different passwords without a request, and on success lands on `/portal`.
    - `PORTAL_SETUP_INVALID` shows "This link no longer works. Ask the clinic desk for a new one."
    - `PORTAL_EMAIL_TAKEN` shows its message and keeps the form.
    - login shows one message for a 401; success opens `/portal`.
    - home shows "Your identity was verified on {date} at {clinic}.", the clinic names, and "Your visits will appear here."; signing out returns to `/portal/login`.
    - `/portal` without a session redirects to `/portal/login`; a reload with a valid refresh cookie stays on `/portal`.
    - Arabic renders each page.
- [ ] **Step 2: Run** the two files with vitest. Expected: FAIL (module not found).
- [ ] **Step 3: Implement**, following `PlatformLogin`, `PlatformLayout`, `platformSession` and `AcceptInvite`. Turnstile actions: `portal-login` and `portal-setup`.
- [ ] **Step 4: Run** `npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS.
- [ ] **Step 5: Look at it** in the browser (Playwright, live build against a stubbed API): patient file panel, setup, login and home, in Arabic (right to left) and English, at 1280 px and 390 px wide. Fix what looks wrong.
- [ ] **Step 6: Commit** `feat(portal): patients set up, sign in and see their portal home`

### Task 8: Documents

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md`, `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md`, `docs/LATER.md`

- [ ] **Step 1: Checklist.** In §9 tick what this PR ships, with the test that proves it, and mark what differs: POR-R1, R2, R3 and R7 "not ported: the desk gives access (D19), so nobody registers themselves"; the two visit rows and R10 "PR 2". Tick the portal auth rows in §1 the same way (register replaced by setup; forgot and reset replaced by a new desk link). Tick SEC-R4. Close Unknown #12. Note that a setup link opens only the clinic that gave it.
- [ ] **Step 2: Roadmap.** Add D19: "Patients get portal access at a clinic desk after an ID card check (2026-12-19, the owner's choice). No self-registration; a new desk link replaces forgot-password, and opens only the clinic that gave it. Visits from a suspended clinic stay visible to the patient." A7 now comes before A6; note PR 1 of 2 on its row.
- [ ] **Step 3: LATER.md.** Add "Portal access for passport patients: needs a card check that isn't a national ID", in the table's style.
- [ ] **Step 4: Commit** `docs: portal access shipped, D19`

## After the last task

- `mvn -q verify` and the full frontend command from `CLAUDE.md`. Expected: PASS.
- Fresh review by a new reviewer agent, then the PR (draft) with its "Fresh review" section.
