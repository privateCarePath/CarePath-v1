# Phase A2 — Auth Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Real staff and platform sign-in on top of A1. A2 adds:
- JWTs for the staff and platform realms, verified on every request;
- session revalidation, so a revoked grant or deactivated credential stops working on the **next request** (A1 carry);
- staff login, refresh rotation and logout, with lockout, uniform failures and the facility gate;
- invites with a 72-hour, one-time link, and invite acceptance that activates the grant;
- platform login with lockout and audit;
- the rate-limit and Turnstile filters on the public auth routes.

**Architecture:** As A0/A1: one Maven module, package `com.carepath`, legacy class names, ported class-for-class unless this plan names a change. Schema in `V3__auth.sql`. Filters go into the chains `SecurityConfig` already marks with `A2 restores` comments, in the order written there.

**Tech Stack:** As A0. jjwt 0.12.x, spring-data-redis and bucket4j are already in the POM. **No new dependencies.**

**Spec:** `docs/port/PORT-CHECKLIST.md` §1 (Auth), §1.6 (ADR-002 gaps), §2.6; `docs/port/A0-CARRIES.md` (A2 rows and "Carries from A1"); roadmap decisions D4, D8 and D14–D16 below.

**Legacy source:** `privateCarePath/carePath` @ `7441f2b`. **Read the legacy class before porting it.** Keep its behaviour unless this plan names a change. If legacy contradicts the plan in a way not listed here, stop and ask.

## Decisions this plan carries (2026-11-30)

| # | Decision | Effect on A2 |
|---|---|---|
| D14 | **Invites last 72 hours and are delivered by hand.** There is no email provider. The inviting admin (or the platform admin, for onboarding) receives the link **once**, as `{APP_BASE_URL}/invite#token=…`, in the 201 response with `Cache-Control: no-store`. Only the SHA-256 of the token is stored. Issuing a new invite for the same user marks the old one used. `EmailNotifier` gains `sendInvite(...)`; the logging stub logs ids only, so a real provider plugs in later. | Closes Unknown #8. AUTH-R14 changes: the token is returned exactly once, never logged and never retrievable again. |
| D15 | **Password reset is deferred.** No staff or patient reset ships in A2. A staff member who forgets a password is re-invited by their clinic admin (this sets a new password on acceptance). | Closes Unknown #9. AUTH-R16…R18 move to the phase that adds an email provider. |
| D16 | **Portal auth moves to A7.** A2 builds the token, refresh and revalidation machinery so a third realm fits, but ships only the staff and platform realms. Portal register, login, refresh, logout and the patient realm's token go to A7 with `patient_account`. | AUTH-R3's portal buckets and `JwtPatientTokenTest` move to A7. `refresh_token` is created STAFF-only; A7 widens its subject CHECK. |

**Not in A2:** the merged frontend's identifier login, facility picker, recovery and signup screens. They implement the proposed Track B contract (B1/B3), not the legacy one. A2 ports the legacy `POST /api/v1/auth/login {email, password, facility_id}`; B1 replaces it.

## Global Constraints

- Everything in the A0 and A1 Global Constraints still holds.
- **Required secrets (A2 list):** the A1 list, plus `TURNSTILE_SECRET_KEY` (required only when `TURNSTILE_ENABLED=true`, Cloudflare test secrets rejected) and `APP_BASE_URL` (required, must start with `https://` outside dev and test).
- **Token lifetimes:** access token 15 minutes (`JWT_TTL`, default `PT15M`); refresh token 30 days (`JWT_REFRESH_TTL`, default `P30D`); invite 72 hours (`INVITE_TTL`, default `PT72H`).
- **A1 tests keep passing unchanged.** `TestAuthentication` installs the same principals the JWT filters build. A2 changes how the principal is created, not its shape (`AuthenticatedUser`, `PlatformAdminPrincipal`).
- **Every state change is a transition** (as A1): refresh claim, invite acceptance, lockout counters and grant activation are each one conditional statement or an atomic upsert. A repeated or concurrent call gets a fixed outcome and writes nothing extra.
- **Uniform failure:** unknown email, wrong password and inactive credential give the same status, code, message and BCrypt cost (dummy hash) in both realms.
- **Logs and errors carry IDs only.** No email, token, password or national ID; rate-limit and lockout keys are HMACs, never plaintext.

## Review Focus

1. **Revocation bites on the next request (A1 carry):** an admin revokes a nurse's grant; the nurse's still-valid access token is refused on its next use, and their next refresh issues no token. Test: `SessionRevalidationIT.revokedGrant_isRefusedOnTheNextRequest`.
2. **Refresh replay:** two refreshes with the same token race. Exactly one gets a new pair; the other gets 401 and the whole family is revoked, and the revocation survives the refusal. Test: `RefreshTokenReuseIT.concurrentRefresh_oneWins_familyRevoked`.
3. **Lockout lost update (ADR-002):** 10 concurrent wrong passwords against one account record 10 failures, not fewer. Test: `LoginAttemptServiceIT.concurrentFailures_areAllCounted`.
4. **Invite replay and expiry:** the same invite accepted twice at once activates once; an expired or superseded invite is refused with the same error as an unknown one. Test: `InviteIT.concurrentAccept_activatesOnce`.
5. **A token from one realm on another:** a platform token on a staff route, a staff token on a platform route, and a token signed with another realm's key are each refused. Test: `JwtRealmIsolationIT`.

---

## File Structure (all under `src/main/java/com/carepath/` unless noted)

```
db/migration/V3__auth.sql                                      (src/main/resources)
domain/RefreshToken.java · domain/InviteToken.java · domain/LoginAttempt.java
repository/RefreshTokenRepository.java · repository/InviteTokenRepository.java · repository/LoginAttemptRepository.java
security/JwtService.java · security/ParsedToken.java · security/JwtAuthenticationFilter.java · security/Tokens.java
security/SessionRevalidationFilter.java · security/RefreshCookie.java · security/RateLimitFilter.java
security/TurnstileFilter.java · security/TurnstileVerifier.java · security/SiteverifyTurnstileVerifier.java
cache/SessionStateCache.java · cache/SessionStateCacheProperties.java
service/AuthService.java (login, acceptInvite) · service/StaffAuthorityService.java · service/LoginAttemptService.java
service/RefreshTokenService.java · service/IssuedSession.java · service/InviteService.java · service/PlatformAuthService.java
service/FacilitySearchService.java · service/SessionStates.java (evict-after-commit helper)
web/AuthController.java · web/PlatformAuthController.java · web/FacilitySearchController.java · web/dto/…
config/RequiredSecretsEnvironmentPostProcessor.java (A2 list) · security/SecurityConfig.java (filters, permits)
```

---

### Task 1: V3 migration (refresh, invite, login attempts)

**Files:** Create `db/migration/V3__auth.sql`. Test `migration/V3AuthIT.java`.

**Interfaces:**
- Produces the §1.4 shapes, with these changes:
  - `refresh_token`: as legacy, but `subject_type` CHECK allows `'STAFF'` only and there is no `patient_account_id` column (D16; A7 adds both). Add `family_id uuid NOT NULL` and index it: legacy finds the family by walking `replaced_by`. Read legacy `RefreshToken` first; if it already carries a family key, keep legacy's name and note it.
  - `invite_token`: as legacy, plus `superseded_at timestamptz`. Partial unique index `ux_invite_token_open ON invite_token (user_id) WHERE used_at IS NULL AND superseded_at IS NULL`, so a user has at most one open invite.
  - `login_attempt`: `identity_key` becomes `varchar(64) CHECK (~ '^[0-9a-f]{64}$')`, an HMAC (AUTH-R1/AUTH-R4); no plaintext email is ever stored.
  - Grants: `SELECT, INSERT, UPDATE` on all three; no `DELETE` (the expired-token purge is A11).

- [ ] **Step 1:** Write `V3AuthIT`: `refreshTokenIsStaffOnly`, `refreshTokenHashIsUnique`, `oneOpenInvitePerUser`, `loginAttemptKeyMustBeHex64`. `appRoleHasNoDelete` already scans every table.
- [ ] **Step 2:** Run it. Expect FAIL.
- [ ] **Step 3:** Write the migration.
- [ ] **Step 4:** Run it, expect PASS, then `mvn -B verify` green.
- [ ] **Step 5:** Commit `feat: V3 auth schema (staff refresh, invites, hashed lockout keys)`.

### Task 2: JWT service and filters for both realms (AUTH-R23)

**Files:** Create `security/JwtService.java`, `security/ParsedToken.java`, `security/JwtAuthenticationFilter.java`, `security/Tokens.java`. Modify `security/SecurityConfig.java` (staff and platform chains; leave the portal chain on its A0 comment). Test `security/JwtServiceTest` (ported, minus the patient cases), `web/JwtRealmIsolationIT`.

**Interfaces:**
- Produces:
  - `JwtService.issueStaff(long userId, long facilityId, long personId, Set<StaffType> staffTypes) -> String` and `issuePlatformAdmin(long platformAdminId) -> String`.
  - `JwtService.parse(String token) -> ParsedToken`, a sealed result of `AuthenticatedUser`, `PlatformAdminPrincipal`, or invalid.
  - HS256 with one key per realm, derived from `JWT_SECRET` as legacy `derive(master, realm)` does. `kid`, `iss` and `aud` per realm.
  - The legacy single-`role` claim and its fallback are **not** ported (A1 R3). A token with no `staff_types` or no `person_id` is invalid.
  - `JwtAuthenticationFilter(JwtService, AuthenticationEntryPoint, Realm expected)`: one instance per chain, built inline (see the `SecurityConfig` note on why it isn't a bean). A token of another realm, a bad signature or an expired token gives 401 through the entry point, and no principal is installed.
  - `Tokens.newOpaqueToken() -> String` (256 random bits, base64url) and `Tokens.sha256Hex(String) -> String`.

- [ ] **Step 1:** Port `JwtServiceTest` and drop its patient and legacy-role cases. Write `JwtRealmIsolationIT`: `platformTokenOnStaffRoute_is401or403`, `staffTokenOnPlatformRoute_is403`, `tokenSignedWithAnotherRealmsKey_is401`, `expiredToken_is401`, `tamperedClaims_is401`. Each case uses a real token on a real A1 route.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Port and wire the filters at the commented positions in the staff and platform chains.
- [ ] **Step 4:** Run, then `mvn -B verify`. Every A1 IT must pass unchanged.
- [ ] **Step 5:** Commit `feat: realm-scoped JWTs for staff and platform`.

### Task 3: Session revalidation (A1 carry: revocation bites on the next request)

**Files:** Create `security/SessionRevalidationFilter.java`, `cache/SessionStateCache.java`, `cache/SessionStateCacheProperties.java`, `service/StaffAuthorityService.java`, `service/SessionStates.java`. Modify `service/ClinicStaffService.java` (evict on revoke) and `SecurityConfig` (after the JWT filter). Test `web/SessionRevalidationIT` (ported, 4, plus the cases below), `cache/SessionStateCacheTest` (8), `cache/SessionStateCacheIT` (3).

**Interfaces:**
- Produces:
  - Legacy `SessionRevalidationFilter`: a staff principal is valid only while its credential is active and its token's `staffTypes` are a subset of the person's ACTIVE grants in that clinic. A platform principal is valid while the admin is active. Otherwise the request gets 401 `SESSION_REVOKED`.
  - `SessionStateCache`: Redis, with legacy's generation guard (read the generation before the database, so a fill can't re-cache a state a concurrent revoke just invalidated). It fails open when Redis is down, as legacy does; log once per minute, not per request.
  - **Change from legacy:** legacy evicted from an entity listener (`SessionStateEvictionListener`). A1 changes grants with conditional JPQL updates, which never fire entity listeners. So eviction is explicit: `SessionStates.evictStaffAfterCommit(long userId)` and `evictPlatformAdminAfterCommit(long id)` register an after-commit eviction. Every write that removes authority calls them: `ClinicStaffService.revoke` (A1), `ClinicStaffService.cancel` (Task 6), and `InviteService.accept` (which re-activates a re-invited user). Each of those write paths has its own "the old token is refused next request" IT; there's no architecture rule for this.
  - `StaffAuthorityService.activeStaffTypes(long personId, long clinicId) -> Set<StaffType>`. No legacy fallback: A1 has no grant-less users.

- [ ] **Step 1:** Port the tests and add these cases:
  - `revokedGrant_isRefusedOnTheNextRequest`: mint a real token for a nurse, revoke the grant through the A1 endpoint, then the same token gets 401.
  - `deactivatedCredential_isRefused`.
  - `adminAndDoctor_losingDoctor_keepsAdminRoutesOnlyAfterRefresh`: the old token holding DOCTOR is refused because its types are no longer a subset.
  - `redisDown_failsOpen_andLogsOnce`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Port and implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: session revalidation; revocation takes effect on the next request`.

### Task 4: Lockout without lost updates (AUTH-R6…R8, ADR-002)

**Files:** Create `domain/LoginAttempt.java`, `repository/LoginAttemptRepository.java`, `service/LoginAttemptService.java`. Test `service/LoginAttemptServiceTest` (8, ported), `service/LoginAttemptServiceIT`.

**Interfaces:**
- Produces:
  - `LoginAttemptService.staffKey(long facilityId, String email)` and `platformKey(String email)`. Each returns an HMAC-SHA256 hex of `realm:facility:lower(trim(email))`, keyed with `RATE_LIMIT_KEY_SECRET` (D8) using a distinct label, so a lockout key never equals a rate-limit key.
  - `assertNotLocked(String key)` (throws `AccountLockedException`, mapped to 429 `ACCOUNT_LOCKED` with `Retry-After`), `recordFailure(String key)` and `recordSuccess(String key)`.
  - **Change (ADR-002):** `recordFailure` is one `INSERT … ON CONFLICT (identity_key) DO UPDATE SET consecutive_failures = login_attempt.consecutive_failures + 1, …, locked_until = <computed in SQL from the new count>`, through `JdbcTemplate`. Legacy did a read-modify-write and swallowed the insert race. The schedule is legacy's: 5 failures lock for 1 minute, doubling to a 30-minute cap.
  - It runs in `REQUIRES_NEW`, so a failed login's rollback can't undo the count (AUTH-R8, now tested).

- [ ] **Step 1:** Port the 8 tests and write `LoginAttemptServiceIT`:
  - `concurrentFailures_areAllCounted` (10 threads, a latch, count == 10);
  - `failureSurvivesOuterRollback`;
  - `keysAreHmacs_noEmailInTheTable`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `fix: atomic lockout counter keyed by HMAC`.

### Task 5: Staff login, refresh rotation and logout (AUTH-R7, R9…R11, R19…R22)

**Files:** Create `service/AuthService.java` (login only in this task), `service/RefreshTokenService.java`, `service/IssuedSession.java`, `security/RefreshCookie.java`, `domain/RefreshToken.java`, `repository/RefreshTokenRepository.java`, `web/AuthController.java`, and the DTOs. Modify `SecurityConfig` (restore the `login`, `refresh` and `logout` permits and their `AuthorizationCoverageTest.PUBLIC_ENDPOINTS` lines). Test `web/AuthIT` (the login cases), `web/LoginFailureUniformityIT` (5), `service/AuthServiceLoginTimingTest` (2), `service/RefreshTokenReuseIT` (2 plus the concurrent case), `web/RefreshCookieIT` (the staff cases), `web/dto/PasswordHandlingTest` (4).

**Interfaces:**
- Produces:
  - `POST /api/v1/auth/login {email, password, facility_id}` returns `200 {access_token, expires_in, user}` and sets the refresh cookie.
    - Lockout is checked first. The `app_user` lookup runs inside `TenantScope.bind(facilityId)` with the email normalised (A0 carry, A1 carry R6).
    - Then password, then `active`, then the facility must be VERIFIED (403 `FACILITY_NOT_VERIFIED`, AUTH-R10).
    - Then ACTIVE grants are read: none gives the same uniform 401 (AUTH-R11).
  - `POST /api/v1/auth/refresh` (cookie) rotates the token and returns a new pair.
    - The claim is legacy's `UPDATE … SET used_at = now() WHERE id = :id AND used_at IS NULL AND revoked_at IS NULL`. Zero rows means a replay: revoke the family in `REQUIRES_NEW`, which survives the 401.
    - Refresh re-reads ACTIVE grants and the credential's `active` flag, and now also refuses a facility that isn't VERIFIED (the ADR-002 gap noted in §1.6).
  - `POST /api/v1/auth/logout` (cookie) revokes the token and clears the cookie, and returns 204 whether or not the token was valid.
  - `RefreshCookie`: `HttpOnly`, `Secure`, `SameSite=Strict`, path `/api/v1/auth`, never in the body (AUTH-R22).

- [ ] **Step 1:** Port the listed tests, cut to the staff realm, and add:
  - `RefreshTokenReuseIT.concurrentRefresh_oneWins_familyRevoked`;
  - `AuthIT.loginEmail_isCaseInsensitive`;
  - `AuthIT.refresh_afterRevoke_dropsTheRevokedType`;
  - `AuthIT.refresh_whenFacilitySuspended_is403`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Port and implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: staff login, rotating refresh tokens and logout`.

### Task 6: Invites and acceptance (STF-R1, AUTH-R12…R15; D14)

**Files:** Create `domain/InviteToken.java`, `repository/InviteTokenRepository.java`, `service/InviteService.java`. Modify `service/AuthService.java` (`acceptInvite`), `service/UserService.java` (`invite`), `service/PlatformAdminService.java` (`onboarded(...)` issues the invite), `service/EmailNotifier.java` and `service/LoggingEmailNotifier.java` (`sendInvite`), `web/UserController.java`, `web/AuthController.java`, `web/PlatformFacilityController.java`. Test `web/InviteIT`, plus the A1 `FacilityOnboardingIT` cases below.

**Interfaces:**
- Produces:
  - `InviteService.issue(long facilityId, long userId) -> IssuedInvite(String inviteUrl, OffsetDateTime expiresAt)`. Any open invite for the user is marked `superseded_at` in the same transaction; the partial unique index backs that up.
  - `POST /api/v1/users/invite` (ADMIN) with `{full_name, email, staff_type, specialty?}`. It creates the person (D13), an inactive `app_user` with no password, a PENDING grant and an invite. Returns 201 `{user_id, staff_role_id, invite_url, expires_at}` with `Cache-Control: no-store`. A duplicate email in the facility gives 409 `EMAIL_TAKEN`. A DOCTOR without a specialty gives 400.
  - `POST /api/v1/users/{id}/invite` (ADMIN): re-invite. It issues a new link and supersedes the old one. Allowed only while the user is inactive; otherwise 409.
  - `POST /api/v1/clinic/staff/{roleId}/cancel` (ADMIN): PENDING → REJECTED with reason `"invite cancelled"`, and the open invite is superseded (A1 carry R10). A grant that isn't PENDING gives 409 `STAFF_ROLE_NOT_PENDING`.
  - `POST /api/v1/platform/facilities` (D10) now also returns `{invite_url, expires_at}` once, issued at `onboarded(...)`.
  - `POST /api/v1/auth/accept-invite {token, password}` (public):
    - Finds the token by hash, unscoped.
    - One conditional `UPDATE invite_token SET used_at = now() WHERE token_hash = :h AND used_at IS NULL AND superseded_at IS NULL AND expires_at > now()`. Zero rows means 400 `INVITE_INVALID`, the same response for unknown, used, superseded and expired.
    - The facility must be VERIFIED, else 403 `FACILITY_NOT_VERIFIED` and the claim rolls back (AUTH-R15).
    - Under `TenantScope.bind(facilityId)`: set the password and `active = true`, and move the user's PENDING grants to ACTIVE with a conditional update.
    - Returns the same body as login and evicts the session state after commit.
  - The URL is `{APP_BASE_URL}/invite#token=…`. It is never logged, and no endpoint returns it again.

- [ ] **Step 1:** Write `InviteIT`:
  - `invite_thenAccept_activatesUserAndGrant_andTokenCannotBeReused`;
  - `concurrentAccept_activatesOnce`;
  - `expiredInvite_isRejected` (clock fixture);
  - `supersededInvite_isRejected_sameErrorAsUnknown`;
  - `acceptForUnverifiedFacility_is403_andTokenStillUsable`;
  - `inviteUrl_isFragmentOnly_andNeverLogged` (OutputCapture);
  - `inviteResponse_isNoStore`;
  - `cancelPendingInvite`;
  - `doctorCallingInvite_is403`;
  - `duplicateEmail_is409`.

  Extend `FacilityOnboardingIT.onboard_returnsInviteUrlOnce`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: 72h one-time invites and acceptance`.

### Task 7: Platform login (STF-R12)

**Files:** Create `service/PlatformAuthService.java`, `web/PlatformAuthController.java`, the DTOs. Modify `service/PlatformAdminAuditWriter.java` (add `recordLogin` in `REQUIRES_NEW`) and `SecurityConfig` (restore the platform login permit). Test `web/PlatformAdminLoginIT` (4), `service/PlatformAdminLoginDefencesTest` (5), `service/PlatformAdminLoginTimingTest` (2).

**Interfaces:**
- Produces `POST /api/v1/platform/auth/login {email, password}`, which returns `200 {access_token, expires_in}`. There is no refresh token (legacy).
  - Check order as legacy: lockout (`platformKey`), lookup by normalised email, dummy BCrypt on a miss, password, then `active`.
  - Every outcome writes `LOGIN_SUCCEEDED` or `LOGIN_FAILED` with a reason (`unknown account`, `wrong password`, `inactive account`, `locked out`). The audit row commits even when the login is refused.

- [ ] **Step 1:** Port the tests and add `loginAudit_survivesTheRefusal` and `noEmailInLogsOrAudit`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: platform login with lockout and audit`.

### Task 8: Rate-limit filter (AUTH-R1…R4; A0 carry)

**Files:** Create `security/RateLimitFilter.java`. Modify `config/RateLimitConfig.java`, `application.yml` (`carepath.security.rate-limit.*`) and `SecurityConfig` (after the JWT filter, where commented). Test `web/RateLimitIT` (the A2 routes), `security/RateLimitClientAddressTest` (restored, filter-driven), `security/RateLimitFilterTest`.

**Interfaces:**
- Produces this bucket table, keyed with `RateLimitKeys` (HMAC, D8):

| Route | Buckets |
|---|---|
| `POST /api/v1/auth/login` | IP 60/min; account 5/min, keyed on `facility_id` and email from the body |
| `POST /api/v1/platform/auth/login` | Same budget as staff login, in separate buckets |
| `POST /api/v1/auth/accept-invite` | IP 10/10min |
| `POST /api/v1/auth/refresh` | IP 60/min |

  - Every bucket is consumed and the strictest wins (AUTH-R2). A rejection is 429 `RATE_LIMITED` with `Retry-After`, before the controller runs.
  - A national ID is never a key (AUTH-R4); no A2 route reads one.
  - The body is read through a caching wrapper, capped at 8 KB. A larger body is 413, not a bypass.
  - A0 carries:
    - Map `BucketExecutionException` to 503 `RATE_LIMIT_UNAVAILABLE` under the bucket's fail mode.
    - Throttle the dead-store WARN to once per minute.
    - Take the credential-log window from properties instead of the hard-coded 2 s.
    - Test the shared credential gate.
    - Resolve the Redis proxy lazily, as today, and say why in the javadoc.
    - Never put a request value in an exception message.

- [ ] **Step 1:** Write the tests:
  - `login_isLimitedPerAccount_andPerIp`;
  - `platformLogin_hasItsOwnBuckets`;
  - `acceptInvite_isLimited`;
  - `oversizedBody_is413_notABypass`;
  - `storeDown_appliesFailMode`.

  Restore `RateLimitClientAddressTest`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: rate-limit filter on the public auth routes`.

### Task 9: Turnstile filter (AUTH-R24; A0 carry part 3)

**Files:** Create `security/TurnstileFilter.java`, `security/TurnstileVerifier.java`, `security/SiteverifyTurnstileVerifier.java`. Modify `CarePathSecurityProperties.Turnstile` (`secretKey`), `RequiredSecretsEnvironmentPostProcessor`, and `SecurityConfig` (after the rate-limit filter). Test `security/TurnstileFilterTest` (5), `security/SiteverifyTurnstileVerifierTest` (12), `security/TurnstileChainWiringTest` (3), all ported.

**Interfaces:**
- Produces the legacy filter with its path map cut to A2's routes: `/api/v1/auth/login` → `staff-login`, `/api/v1/platform/auth/login` → `platform-login`, `/api/v1/auth/accept-invite` → `accept-invite`.
  - It reads `X-Turnstile-Token` and keys off `carepath.security.turnstile.enabled`. It checks the Siteverify `action`.
  - When enabled, `TURNSTILE_SECRET_KEY` is required and the Cloudflare test secrets are rejected.
  - The Track B paths named in the A0 carry (`/auth/recovery/request`, `/signup/start`) are added with their endpoints in B1/B3. Record this in A0-CARRIES.

- [ ] **Step 1:** Port the tests, cut the path cases, and add `secretRequiredOnlyWhenEnabled`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: Turnstile on the public auth routes`.

### Task 10: Facility search for the login form (§1.1)

**Files:** Create `service/FacilitySearchService.java`, `web/FacilitySearchController.java`, the DTOs. Modify `SecurityConfig` and `PUBLIC_ENDPOINTS` (restore the permit). Test `service/FacilitySearchServiceTest` (5, ported), `web/FacilitySearchIT`.

**Interfaces:**
- Produces public `POST /api/v1/facilities/search {name?, lat?, lng?}`. It returns `{id, name, type, address}` only, for **VERIFIED** facilities only, capped at 20 results, using the unscoped `FacilityRepository`. It is rate limited at IP 30/min (add the row to Task 8's table).

- [ ] **Step 1:** Port the tests and add `onlyVerifiedFacilities` and `noSensitiveFields`.
- [ ] **Step 2:** Run. Expect FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Run, then `mvn -B verify`.
- [ ] **Step 5:** Commit `feat: public facility search for login`.

### Task 11: A2 carries, coverage and docs

- [ ] **Step 1:** Clear the remaining A2 rows in `A0-CARRIES.md`:
  - a real-socket test that error-dispatched responses carry the security headers, with the positive control in `ContainerErrorShapeIT`, and the rename and HSTS fix noted there;
  - audit every `${X:}` presence-versus-blank consumer;
  - fix the dangling `{@link}`s and the stale `ApiErrorController` javadoc;
  - detect an out-of-order `TenantScope` close;
  - fix the "A1+" wording at `AuthorizationCoverageTest:185`;
  - make the container 503 path log;
  - restore `fsync=off` on the test Postgres command.
- [ ] **Step 2:** In `AuthorizationCoverageTest`, name every A2 route; `PUBLIC_ENDPOINTS` gains exactly login, refresh, logout, accept-invite, facilities/search and platform/auth/login. Add anonymous and realm cases for each new route to `DenyByDefaultSecurityTest`.
- [ ] **Step 3:** In `PORT-CHECKLIST.md`:
  - Tick AUTH-R1…R13, R15, R19…R24, the A2 rows of §1.1, and the §1.6 `recordFailure` and refresh-verified rows.
  - Mark AUTH-R14 as changed by D14. Strike AUTH-R16…R18 and the portal §1.1 rows as moved (D15, D16).
  - Close Unknowns #8 and #9.
  - Move the portal auth tests to A7's roadmap row (D14–D16 are added to the roadmap with this plan).
- [ ] **Step 4:** Run `mvn -B verify`. Expect green.
- [ ] **Step 5:** Commit `chore: A2 coverage, carries and checklist`.

---

## Done criteria for A2

- CI (`mvn -B verify`) is green, and every A1 test passes unchanged.
- A real staff session works end to end in an IT: onboard → accept invite → login → call an A1 route → refresh → revoke → the next request is refused → logout.
- The checklist rows in Task 11 are ticked, and Unknowns #8 and #9 are closed against D14 and D15.
- These are deferred:
  - portal realm auth (D16): A7;
  - password reset (D15): the phase that adds an email provider;
  - the expired-token purge job and `@SchedulerLock`: A11;
  - identifier login, the facility picker, recovery and signup (the merged frontend's contract): B1/B3.
