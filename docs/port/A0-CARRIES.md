# Phase A0: carries into later phases

These items came out of the A0 task reviews and the final review. Each phase's plan must pick up its rows before work starts.

## Must-plan (load-bearing)

| Phase | Item |
|---|---|
| **A1/A2** | **D5 fail-closed breaks legacy no-tenant call sites.** Legacy `FacilityRepository` and `AppUserRepository` extend `TenantScopedRepository`. `AuthService.login` (`users.findByFacilityIdAndEmail`, `facilities.findById`) and `FacilitySearchService` run with no tenant. Planned fix: an unscoped `FacilityRepository` (facility is the tenant root), and `TenantScope.bind(facilityId)` around the login lookup. |
| **A1/A2** | **Native queries are banned on tenant repositories** (`TenantArchitectureTest`). Legacy `ClinicalDocumentRepository`, `MyRecordRepository`, `DoctorCredentialRepository` and others use `nativeQuery = true`. Each must be rewritten as JPQL, or given an explicit `facility_id` predicate plus a tested rule exemption. |
| **A3** | **The tenant pin is keyed to the thread, not the persistence context** (`TenantFilterAspect`). `REQUIRES_NEW` inherits the outer pin, which is over-strict. `SUPPORTS` can span transactions with no pin, which is under-strict. Legacy `AccessLogWriter.recordPatientAccess` writes rows for several facilities in one `REQUIRES_NEW` transaction with no tenant bound. Choose one: re-key the pin per session or `EntityManagerHolder`; use an insert-only, non-tenant audit writer that sets `facility_id` explicitly; or use one `REQUIRES_NEW` transaction per facility under `TenantScope.bind`. Also swap `bindResource`/`registerSynchronization` so they run in the right order. |
| **A2** | **Security headers on ERROR dispatch.** Add a real-socket test that error-dispatched responses carry the headers, and a positive control in `ContainerErrorShapeIT`. Rename `a404FromTheErrorDispatch_carriesTheBaselineSecurityHeaders`, which is a plain MockMvc request. Drop HSTS from the pre-chain gap test, because it is vacuous over http. Errors raised *before* the security chain carry no security headers; this is a documented gap. |
| **A2** | **Rate-limit filter.** Wire `RateLimitFilter` using `RateLimitConfig.limiter(...)`. Restore the filter-driven `RateLimitClientAddressTest`. Decide how to map `BucketExecutionException` (CAS retries exceeded, currently a 500). Throttle the per-call WARN when the store is dead. Fix the hard-coded 2s credential-log window in the public `RedisRateLimiter` constructor. Test the shared credential gate. Decide whether to resolve the proxy eagerly at startup. Filters must never put request values in exception messages, because Tomcat logs them. |
| **A2** | `${X:}` placeholders resolve to `""`, not null. Check every presence-vs-blank consumer. |
| **A2** | **Turnstile vs. the new frontend.** Setting `TURNSTILE_ENABLED` would make the login, signup and recovery forms in `frontend/` fail, for three reasons. (1) `SHELL_CONTENT_SECURITY_POLICY` (and its copy in `frontend/vite.config.ts`) blocks the widget, which needs `script-src https://challenges.cloudflare.com` and `frame-src https://challenges.cloudflare.com` ([Cloudflare's CSP reference](https://developers.cloudflare.com/turnstile/reference/content-security-policy/)). Add them only to the shell policy, and only when Turnstile is on. (2) The frontend never sends `X-Turnstile-Token`. It needs an explicit-render widget component (`api.js?render=explicit`): render once in an effect, `turnstile.remove()` on unmount (StrictMode renders twice), and `turnstile.reset()` after every failed submit, because a token is single-use and valid for 5 minutes. Keep the mock's tests passing with Cloudflare's test site key. (3) The filter's path list must also cover the design's B1/B3 endpoints (`/auth/login`, `/auth/recovery/request`, `/signup/start`), not just the legacy paths. |

## Smaller follow-ups

- **A1:**
  - Revisit the `platform_admin` UPDATE grant. Legacy only grants SELECT, INSERT.
  - Generalise `appRoleHasNoDelete` to scan every table.
  - Parameterise the per-secret min-length tests when adding `PLATFORM_ADMIN_PASSWORD`.
  - Fix the `MissingSecretException` javadoc.
  - Add an architecture rule banning `EntityManager` injection outside `repository` and `tenant`, because direct queries after a repository call are unfiltered.
  - Fix the id rule: it doesn't accept `@Version` or a getter `@Id`.
  - Consider deleting `ErrorResponse.of(...)`.
  - Document that `getReferenceById` is now eager and throws a translated exception.
- **A2:**
  - Fix the dangling `{@link}`s.
  - Detect out-of-order `TenantScope` close.
  - Fix the stale `ApiErrorController` javadoc ("exception never read").
  - Fix the "A1+" wording at `AuthorizationCoverageTest:185`.
  - Make the container 503 path log.
  - Restore `fsync=off` on the test Postgres command.
- **A4:**
  - Empty `fieldErrors {}` is returned for global-only errors.
  - DispatcherServlet logs the resolved exception at DEBUG; handle with SEC-R11.
- **A10:** `ScheduledLockProxyIT` should assert `lock_until > now()`.
- **A11:**
  - Set `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` in prod and add a startup guard. Tomcat's default trusts RFC1918 and 100.64/10.
  - Reject a wildcard CORS origin at startup.
  - Add `ActuatorSecurityIT` probe and `/actuator` discovery cases.
  - Add alerting on "Rate-limit store rejected credentials".
  - Document Redis-URL deployments against `REDIS_PASSWORD` validation.
  - Fix the DEPLOYMENT.md reference.
  - Add CI `timeout-minutes` and report upload.
- **B1:** move to code-only errors, which removes the `safeValue`/`safeKey` heuristics.
