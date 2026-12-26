# Phase A0: carries into later phases

These items came out of the A0 task reviews and the final review. Each phase's plan must pick up its rows before work starts.

## Must-plan (load-bearing)

| Phase | Item |
|---|---|
| **A1/A2** | ✅ **Done** (A1: unscoped `FacilityRepository`; A2: login, refresh and invite acceptance bind `TenantScope.bind(facilityId)`). Was: **A1 half done** (unscoped `FacilityRepository`; the verification gate and platform realm read it with no tenant). **A2 half open:** `TenantScope.bind(facilityId)` around the login lookup. **D5 fail-closed breaks legacy no-tenant call sites.** Legacy `FacilityRepository` and `AppUserRepository` extend `TenantScopedRepository`. `AuthService.login` (`users.findByFacilityIdAndEmail`, `facilities.findById`) and `FacilitySearchService` run with no tenant. Planned fix: an unscoped `FacilityRepository` (facility is the tenant root), and `TenantScope.bind(facilityId)` around the login lookup. |
| **A1/A2** | **Native queries are banned on tenant repositories** (`TenantArchitectureTest`). Legacy `ClinicalDocumentRepository`, `MyRecordRepository`, `DoctorCredentialRepository` and others use `nativeQuery = true`. Each must be rewritten as JPQL, or given an explicit `facility_id` predicate plus a tested rule exemption. |
| **A3** | **The tenant pin is keyed to the thread, not the persistence context** (`TenantFilterAspect`). `REQUIRES_NEW` inherits the outer pin, which is over-strict. `SUPPORTS` can span transactions with no pin, which is under-strict. Legacy `AccessLogWriter.recordPatientAccess` writes rows for several facilities in one `REQUIRES_NEW` transaction with no tenant bound. Choose one: re-key the pin per session or `EntityManagerHolder`; use an insert-only, non-tenant audit writer that sets `facility_id` explicitly; or use one `REQUIRES_NEW` transaction per facility under `TenantScope.bind`. Also swap `bindResource`/`registerSynchronization` so they run in the right order. |
| **A2** | ✅ **Done in A2** (`ContainerErrorShapeIT.anErrorDispatchedAfterTheChain_carriesTheSecurityHeaders`, rename in `SecurityHeadersIT`, HSTS dropped from the gap test). **Security headers on ERROR dispatch.** Add a real-socket test that error-dispatched responses carry the headers, and a positive control in `ContainerErrorShapeIT`. Rename `a404FromTheErrorDispatch_carriesTheBaselineSecurityHeaders`, which is a plain MockMvc request. Drop HSTS from the pre-chain gap test, because it is vacuous over http. Errors raised *before* the security chain carry no security headers; this is a documented gap. |
| **A2** | ✅ **Done in A2** (`RateLimitFilter`/`RateLimitPolicy`; BucketExecutionException applies the fail mode; WARN throttled; credential window a parameter; shared gate tested; proxy stays lazy). **Rate-limit filter.** Wire `RateLimitFilter` using `RateLimitConfig.limiter(...)`. Restore the filter-driven `RateLimitClientAddressTest`. Decide how to map `BucketExecutionException` (CAS retries exceeded, currently a 500). Throttle the per-call WARN when the store is dead. Fix the hard-coded 2s credential-log window in the public `RedisRateLimiter` constructor. Test the shared credential gate. Decide whether to resolve the proxy eagerly at startup. Filters must never put request values in exception messages, because Tomcat logs them. |
| **A2** | ✅ **Done in A2** (audited; `LoginAttemptService` and `InviteService` now refuse a blank value by name). `${X:}` placeholders resolve to `""`, not null. Check every presence-vs-blank consumer. |
| **A2** | ✅ **Part 3 done in A2** for login, platform login and accept-invite (`TurnstileFilter`, `TURNSTILE_SECRET_KEY` required when enabled). The Track B paths (`/auth/recovery/request`, `/signup/start`) are a B1/B3 carry below. **Turnstile vs. the new frontend.** Parts 1 and 2 are done; part 3 waits for the filter. (1) ✅ `SecurityConfig.shellContentSecurityPolicy(boolean)` adds `https://challenges.cloudflare.com` to `script-src` and a `frame-src`, on the shell documents only, when `carepath.security.turnstile.enabled` (`TURNSTILE_ENABLED`) is on. `frontend/src/shellCsp.ts` mirrors it. `ShellCspTurnstileTest` and `frontend/src/turnstile.test.tsx` pin the same strings. Checked in Chromium against the real widget with the backend's headers, `Referrer-Policy: no-referrer` included: it loads, solves and causes no CSP violation. (2) ✅ `useTurnstile` (`frontend/src/components/Turnstile.tsx`) renders an explicit widget, gates submit, resets after every request and sends `X-Turnstile-Token` on login, recovery request, signup start and both resends. It is off unless the build sets `VITE_TURNSTILE_SITE_KEY`. (3) **Open, with the A2 port of `TurnstileFilter`:** its path list must cover the new endpoints `POST /api/v1/auth/login`, `/api/v1/auth/recovery/request` and `/api/v1/signup/start`, plus the legacy portal and platform logins. It reads the token from `X-Turnstile-Token`, keys off the same `carepath.security.turnstile.enabled` switch, and makes `TURNSTILE_SECRET_KEY` required when that switch is on. Optionally check the Siteverify `action` (`login` / `recovery` / `signup`). |

## Smaller follow-ups

- **A1:** ✅ all cleared in phase A1.
  - ✅ Revisit the `platform_admin` UPDATE grant: revoked in V2 (R13).
  - ✅ Generalise `appRoleHasNoDelete` to scan every table (`V2FacilityStaffIT`).
  - ✅ Parameterise the per-secret min-length tests (`eachSecretEnforcesItsMinimumLength`).
  - ✅ Fix the `MissingSecretException` javadoc (it is thrown by the environment post-processor).
  - ✅ `ArchitectureTest.noEntityManagerOutsideRepositoryAndTenant`.
  - ✅ The id rule accepts a getter `@Id` and `@Version` (`TenantArchitectureTest`).
  - ✅ `ErrorResponse.of(...)` deleted; `ErrorSourceHygieneTest` keeps it from returning.
  - ✅ `TenantAwareJpaRepository.getReferenceById` documents that it is eager and throws a translated not-found.
- **A2:** ✅ all cleared in phase A2.
  - ✅ Fix the dangling `{@link}`s.
  - ✅ Detect out-of-order `TenantScope` close.
  - ✅ Fix the stale `ApiErrorController` javadoc ("exception never read").
  - ✅ Fix the "A1+" wording at `AuthorizationCoverageTest:185`.
  - ✅ Make the container 503 path log.
  - ✅ Restore `fsync=off` on the test Postgres command.
- **A4:**
  - Empty `fieldErrors {}` is returned for global-only errors.
  - DispatcherServlet logs the resolved exception at DEBUG; handle with SEC-R11.
- **A10:** ✅ Done in A11: `ScheduledLockProxyIT` asserts `lock_until > now()`.
- **A11:** all cleared, one of them put off.
  - ✅ The app doesn't start outside dev and test until `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` is set
    (`RequiredSecretsEnvironmentPostProcessorTest`).
  - ✅ A wildcard CORS origin stops the start (the same test).
  - ✅ `ActuatorSecurityIT` tries the probes and the `/actuator` list.
  - Alerting on "Rate-limit store rejected credentials" waits for metrics: `docs/LATER.md`, "Metrics and dashboards".
  - ✅ `application.yml` says what a Redis address means for `REDIS_PASSWORD`.
  - ✅ The message about missing settings names `deploy/server/README.md`.
  - ✅ CI has `timeout-minutes`. The test report isn't uploaded: the log says which test failed and why.
- **B1:** move to code-only errors, which removes the `safeValue`/`safeKey` heuristics.

## Carries from A1

| Phase | Item |
|---|---|
| **A2** | ✅ **Done in A2.** **Invite on onboarding (D10).** Hook invite issuance onto `PlatformAdminService.onboarded(...)`, the single call site; the grant is PENDING and the credential has no password. |
| **A2** | ✅ **Done in A2.** **Revocation must bite on the next request.** A1 tests install the principal directly, so a revoked grant's type stays on that principal. A2's JWT filter must re-derive `staffTypes` from ACTIVE grants (or legacy `SessionStateEvictionListener`'s equivalent) so a revoke or a credential deactivation takes effect without waiting for token expiry. Add an IT: revoke, then the same token is refused. |
| **A2** | ✅ **Done in A2.** **Cancel a PENDING invite.** With D11 a mistaken invite can only sit PENDING; A1 has no endpoint to cancel it (R10). |
| **A2** | ✅ **Done in A2.** **Emails are lower-case (R6).** Login and invite lookups must normalise with `PersonIdentityService.normalizeEmail` before querying; the schema rejects mixed case. A request email with surrounding spaces fails `@Email` (400) rather than being trimmed. |
| **A2** | ✅ **Done in A2.** **Platform login (STF-R12)** and `PlatformAdminLoginIT`; login-audit rows use `REQUIRES_NEW` (decision rows join the decision's transaction, see `PlatformAdminAuditWriter`). |
| **A2** | ✅ **Done in A2** (`AuthIT`: login to a SUSPENDED facility is 403 and a VERIFIED one succeeds; login and the gate share `Facility.isVerified`; the backfill case has no meaning without legacy data). Legacy `FacilityVerificationGateIT` login cases (5): login against PENDING/REJECTED/SUSPENDED, login after verification, and the backfilled facility. |
| **A3** | STF-R6: the acting admin's grant on revoke (`access_log`). |
| **A4** | `NationalIdRedactedInToStringTest` DTO cases, `findOrCreate`, `attachNationalId`, the parser; `/me/profile` (STF-R9). |
| **A5** | STF-R8: staff profile authored visits, own-patient and diagnosis exclusions. |

## Carries from A2

| Phase | Item |
|---|---|
| **A7** | **Portal auth (D16):** patient realm token, portal register/login/refresh/logout, portal rate-limit buckets and Turnstile paths, `refresh_token` PATIENT branch, `JwtPatientTokenTest`, the portal cases of `RefreshCookieIT` and `LoginFailureUniformityIT`, and the portal chain's JWT/revalidation/rate-limit/Turnstile filters (marked `A7 restores` in `SecurityConfig`). |
| **Email provider phase** | ✅ **Password reset done for staff (D26):** AUTH-R16…R18 and `MailSender` (Resend). Left: invites by email (handed over by the admin today). |
| **A11** | ✅ **Done in A11** (`CredentialCleanupJob`, V20: one function that runs as the owner; the app role still has no DELETE). Purge expired `refresh_token`, `invite_token` and old `login_attempt` rows with a `@SchedulerLock` job under a role that may DELETE (the app role has no DELETE). |
| **B1/B3** | Turnstile paths for the Track B routes (`/auth/recovery/request`, `/signup/start`), and the identifier login + facility picker that replace `POST /api/v1/auth/login {email, password, facility_id}`. |
| **Ops** | ✅ **Done** (`deploy/server`: `.env.example`, `gen-secrets.sh`, README). `APP_BASE_URL` (https) and, when Turnstile is on, `TURNSTILE_SECRET_KEY` are now required secrets; `RATE_LIMIT_KEY_SECRET` also keys lockout rows. Add them to the deployment docs. |
