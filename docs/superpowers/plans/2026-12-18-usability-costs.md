# Small Usability Costs (#6) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove three small frictions without weakening security, in Arabic and English:
- The operator survives a reload, within 30 minutes idle and 8 hours since sign-in.
- Staff see their last clinic already picked on the sign-in page.
- Label lists on one page line up.

**Architecture:**
- **Operator session.** It gets its own rotating refresh token, copied from the staff
  design (`RefreshTokenService`, `RefreshCookie`) but kept separate in table, cookie, path
  and service, so the two realms never share a credential.
- **Remembered clinic.** It is a second localStorage key that sign-out leaves in place.
- **Labels.** The label fix is one CSS rule, then a screenshot sweep in ar and en.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Security, Flyway, Postgres 16, Testcontainers;
React 18 + TS, Vitest + Testing Library; Playwright (Chromium) for the sweep.

**Spec:** `docs/superpowers/specs/2026-12-18-usability-costs-design.md`

## Global Constraints

**Operator cookie and token**
- Operator idle window: `carepath.security.platform.refresh-idle`, default `PT30M`.
- Absolute cap: `carepath.security.platform.session-max`, default `PT8H`.
- Token expiry: `expires_at = min(issued_at + idle, session_started_at + session-max)`.
  `session_started_at` is carried unchanged through rotations.
- Cookie: `carepath_platform_refresh`, `HttpOnly; Secure; SameSite=Strict;
  Path=/api/v1/platform/auth`, `Max-Age` = seconds until `expires_at`. The token is never in a
  response body.
- Only the SHA-256 hash is stored.
- A replayed or raced token revokes every open token of that operator, and that revocation
  commits even though the refresh is refused.
- The access token stays in memory only. No token, password or email goes in
  localStorage, sessionStorage, a readable cookie or a URL.

**Routes**
- Refresh and logout are public routes that read the cookie.
- Refresh answers 401 with the existing uniform error and clears the cookie on refusal.
- Logout always answers 200 and never says whether a token existed.
- Both are rate limited at IP 60/min, using the existing `refreshIp` bucket and their own
  bucket names.

**Audit**
- New actions `LOGOUT` and `REFRESH_REUSE`. They carry no facility.
- A routine refresh is not audited.

**Copy and layout**
- Every new or changed line of copy ships in **ar and en**.
- The layout fixes hold in RTL and LTR, on desktop (1280×800) and phone (390×844).
- CSP stays `'self'` only: no inline script or style.

**Staff remembered clinic**
- Key `carepath.staff.lastClinic`, holding `{id, name, address}` and nothing else.
- Sign-out leaves it in place. No review-status tag is shown from it.

## Review Focus

- **Two tabs refresh at once after a reload.** Both send the same cookie, one wins and one is
  a "replay", so the operator would be signed out in both tabs and an audit row written for
  nothing. Expected: a reload in one tab never signs the operator out.
  → Task 2 test `platform: concurrent restores share one refresh`. The client deduplicates
  in-flight refreshes within a tab. Across tabs, the IT pins the server behaviour:
  `refresh_raceOfTheSameToken_isAReplay`.
- **An operator deactivated mid-session reloads.** Expected: signed out.
  → Task 1 `refresh_inactiveOperator_is401_andClearsTheCookie`.
- **A staff refresh cookie sent to the platform refresh, or the other way round.**
  Expected: refused, nothing rotated.
  → Task 1 `refresh_withAStaffCookie_is401` and `staffRefresh_ignoresThePlatformCookie`.
- **A stored last clinic that is malformed, or a clinic that is no longer verified.**
  Expected: the sign-in page opens empty for bad data. A clinic that is no longer verified
  shows the server's existing message.
  → Task 3 `opens empty when the stored clinic is unreadable`.
- **An Arabic-only overflow.** A long Arabic label wraps into the value column on phone.
  Expected: no label overlaps its value in either language.
  → Task 4's sweep screenshots ar-phone for every screen with a label list.

---

### Task 1: Operator refresh token (backend)

**Files:**
- Create: `src/main/resources/db/migration/V9__platform_refresh.sql`
- Create: `src/main/java/com/carepath/domain/PlatformRefreshToken.java`
- Create: `src/main/java/com/carepath/repository/PlatformRefreshTokenRepository.java`
- Create: `src/main/java/com/carepath/service/PlatformSessionService.java`
- Create: `src/main/java/com/carepath/security/PlatformRefreshCookie.java`
- Create: `src/main/java/com/carepath/web/dto/PlatformSessionResponse.java`
- Modify: `PlatformAuthService.java` (login returns `IssuedSession<PlatformAdminAuthResponse>`), `PlatformAuthController.java`, `PlatformAdminAuditAction.java`, `PlatformAdminAuditWriter.java` (`recordLogin` → `recordSession`, which accepts `LOGIN_SUCCEEDED`, `LOGIN_FAILED`, `LOGOUT`, `REFRESH_REUSE`), `SecurityConfig.java` (two permitAll lines and the rewritten CSRF comment on the platform chain), `RateLimitPolicy.java`, `CarePathSecurityProperties.java` (`platform.refreshIdle`, `platform.sessionMax`), `application.yml`
- Test: Create `src/test/java/com/carepath/web/PlatformRefreshCookieIT.java`. Modify `AuthorizationCoverageTest` (two public routes), `DenyByDefaultSecurityTest` (paths in the A2 list), `RateLimitFilterTest`, `PlatformAdminLoginIT` (login now sets the cookie).

**Interfaces:**
- Produces, over HTTP:
  - `POST /api/v1/platform/auth/login` → body `{token, expires_in}` plus `Set-Cookie`.
  - `POST /api/v1/platform/auth/refresh` → `{token, expires_in, email}` plus a rotated
    cookie, or 401 with the cookie cleared.
  - `POST /api/v1/platform/auth/logout` → 200 `{status: "ok"}` with the cookie cleared.
- Produces, in Java:
  - `PlatformSessionService.issue(long adminId, OffsetDateTime sessionStartedAt): IssuedToken`,
    where `IssuedToken` is a record `(String raw, OffsetDateTime expiresAt)`.
  - `PlatformSessionService.refresh(String raw): IssuedSession<PlatformSessionResponse>`.
  - `PlatformSessionService.revoke(String raw)`.
  - `PlatformRefreshCookie.issue(String raw, OffsetDateTime expiresAt)`.
  - `PlatformRefreshCookie.clear()`.
- `PlatformSessionResponse(String token, long expiresIn, String email)`: its `toString`
  hides the token, as `PlatformAdminAuthResponse` does.

- [ ] **Step 1: Write the failing tests** in `PlatformRefreshCookieIT`. Mirror `RefreshCookieIT`'s helpers and log in through `/api/v1/platform/auth/login` with a seeded operator, as `PlatformAdminLoginIT` does.
  - `login_setsThePlatformCookie_withEveryAttribute_andNoTokenInTheBody`:
    - Name `carepath_platform_refresh`.
    - `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/api/v1/platform/auth`.
    - `0 < Max-Age <= 1800`.
    - The body contains neither the cookie value nor "refresh".
  - `refresh_rotatesTheCookie_andReturnsATokenAndTheEmail`:
    - 200; the new cookie value differs from the old.
    - `token` is set, and `email` equals the operator's.
    - `GET /api/v1/platform/facilities` with that token is 200.
  - `refresh_withoutACookie_is401`.
  - `refresh_withAStaffCookie_is401`: send a staff `carepath_refresh` value under the
    platform cookie name.
  - `staffRefresh_ignoresThePlatformCookie`: `POST /api/v1/auth/refresh` carrying only the
    platform cookie → 401.
  - `refresh_replayedToken_revokesEveryOpenToken_andAudits`:
    - Refresh with A → B. Refresh with A again → 401.
    - Then B → 401.
    - One `platform_admin_audit_log` row with action `REFRESH_REUSE` for the operator.
  - `refresh_raceOfTheSameToken_isAReplay`: two threads refresh the same cookie. Exactly one
    gets 200, and afterwards no token of the operator is usable.
  - `refresh_afterTheIdleWindow_is401_andClearsTheCookie`: set the row's `expires_at` to
    `now() - 1 second` by SQL. The response has `Max-Age=0`.
  - `refresh_neverReachesPastTheSessionCap`: set `session_started_at` to `now() - 7h50m` by
    SQL, then refresh → 200. The new row's `expires_at` is `<= session_started_at + 8h`,
    and its cookie's `Max-Age <= 600`.
  - `refresh_inactiveOperator_is401_andClearsTheCookie`: set `platform_admin.active = false`.
  - `logout_revokesTheToken_clearsTheCookie_andAudits`: logout → 200 and `Max-Age=0`. A
    refresh with the old cookie → 401. One `LOGOUT` audit row.
  - `logout_withoutACookie_is200`.

- [ ] **Step 2: Run it to verify it fails**

  Run: `mvn -q -B -Dit.test=PlatformRefreshCookieIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`
  Expected: FAIL. There is no cookie on login, and refresh and logout are 404 or 401.

- [ ] **Step 3: Implement.**
  - **V9 migration.**
    - Table `platform_refresh_token` with the spec's columns: FK to `platform_admin`,
      `ux_platform_refresh_token_hash` UNIQUE, and indexes on `platform_admin_id` and
      `expires_at`.
    - Replace `platform_admin_audit_log_action_check` so it also allows `LOGOUT` and
      `REFRESH_REUSE`.
    - Replace `platform_admin_audit_log_decision_names_both` so those two are exempt from
      naming a facility, like the login actions.
    - Widen `action` if 13 characters does not fit; `VARCHAR(20)` already fits.
  - **Service.** `PlatformSessionService` follows `RefreshTokenService`:
    - A conditional `claim` UPDATE.
    - `noRollbackFor = InvalidRefreshTokenException`.
    - Replay revokes all of the operator's tokens and calls `recordSession(REFRESH_REUSE, adminId, "refresh token reuse detected")`.
    - The operator is re-read and must be `active`.
    - The access token comes from `jwtService.issuePlatformAdmin`.
  - **Login.** `PlatformAuthService.login` issues the first token with
    `sessionStartedAt = now`.
  - **Controller.** It sets or clears the cookie as `AuthController` does. On an
    `InvalidRefreshTokenException` from the platform refresh, answer the existing 401 shape
    with `PlatformRefreshCookie.clear()` in `Set-Cookie`.
  - **Logout audit.** Logout audits `LOGOUT` only when the token matched an operator. The
    response is the same either way.
  - **Rate limits.** In `RateLimitPolicy`, add `/api/v1/platform/auth/refresh` as
    `platform-refresh-ip` and `/api/v1/platform/auth/logout` as `platform-logout-ip`. Both
    use `config.getRefreshIp()` with `FailMode.OPEN` and `KeyKind.IP`.

- [ ] **Step 4: Add the security-list tests and run everything above.**
  - `AuthorizationCoverageTest.PUBLIC_ENDPOINTS` gets `"POST /api/v1/platform/auth/refresh"`
    and `"POST /api/v1/platform/auth/logout"`, with a comment that they read the platform
    cookie.
  - `DenyByDefaultSecurityTest` gets both paths in its A2 public list.
  - `RateLimitFilterTest.platformRefreshAndLogout_areLimitedPerIp`: the 61st call from one
    IP within a minute is 429, for each route.

  Run: `mvn -q -B -Dit.test='PlatformRefreshCookieIT,PlatformAdminLoginIT,RefreshCookieIT' -Dtest='AuthorizationCoverageTest,DenyByDefaultSecurityTest,RateLimitFilterTest' -Dsurefire.failIfNoSpecifiedTests=false verify`
  Expected: PASS.

- [ ] **Step 5: Full suite, then commit**

  Run: `mvn -q verify`, then count with the usual awk line.
  Expected: 0 failures, 0 errors.

  ```bash
  git add -A src && git commit -m "feat(platform): operator session survives a reload (30 min idle, 8 h cap)"
  ```

### Task 2: Operator session in the browser

**Files:**
- Modify: `frontend/src/api/platform.ts` (`refresh()`, `logout()`, and one in-flight refresh shared by concurrent callers), `frontend/src/state/platformSession.tsx` (a `restoring` state, restore on mount, refresh-and-retry once on 401, `signOut` calls logout), `frontend/src/screens/platform/PlatformLayout.tsx` (while `restoring`, render the loading state, not a redirect), `frontend/src/i18n/messages.ts`, and the `frontend/src/api/mock.ts` and `live.ts` wiring if `platformApi` is routed through them
- Test: `frontend/src/screens/platform/*.test.tsx`, beside the existing platform tests (use the file that already renders `PlatformLayout`)

**Interfaces:**
- Consumes: Task 1's three routes.
- Produces:
  - `platformApi.refresh(): Promise<{ email: string } | null>`: null on 401, and other
    errors are rethrown.
  - `platformApi.logout(): Promise<void>`: drops the in-memory token whatever happens.
  - `usePlatformSession().restoring: boolean`.

- [ ] **Step 1: Write the failing tests.** Use the test backend, which throws on unexpected
  paths.
  - `platform: a reload with a live cookie opens the clinics list, not the sign-in`:
    refresh → 200 with `{token, expires_in, email:'ops@carepath.test'}`. The clinics heading
    is shown, the header shows the email, and the sign-in heading never appears.
  - `platform: a reload with no cookie opens the sign-in`: refresh → 401.
  - `platform: a 401 mid-session refreshes once and retries the call`: the first
    `GET /platform/facilities` → 401, refresh → 200, the second GET → 200. The list renders,
    and there was exactly one refresh.
  - `platform: a 401 that refresh cannot fix signs out`.
  - `platform: concurrent restores share one refresh`: two calls to `platformApi.refresh()`
    in the same tick make one request.
  - `platform: sign out calls logout and opens the sign-in`.
  - `platform: the sign-in note states the session limits` in ar and en, using the new copy
    from Step 3.

- [ ] **Step 2: Run to verify it fails**

  Run: `cd frontend && npx vitest run src/screens/platform`
  Expected: the new tests FAIL.

- [ ] **Step 3: Implement.** Reword `platform.login.reloadNote` in both languages:
  - **en:** "For your security, you're signed out after 30 minutes without activity, or 8 hours after signing in."
  - **ar:** "لحمايتك، هنطلّعك من الحساب بعد ٣٠ دقيقة من غير استخدام، أو بعد ٨ ساعات من الدخول."

  Use the loading copy `common.loading` if it exists; otherwise add it in ar and en.

- [ ] **Step 4: Run to verify it passes**

  Run: `cd frontend && npm test && npm run typecheck`
  Expected: all PASS.

- [ ] **Step 5: Commit**

  ```bash
  git add frontend && git commit -m "feat(platform): keep the operator signed in across a reload"
  ```

### Task 3: Staff sign-in remembers the last clinic

**Files:**
- Modify: `frontend/src/state/staffSession.tsx`:
  - Add `LAST_CLINIC_KEY = 'carepath.staff.lastClinic'`, `rememberLastClinic(f)` and an
    exported `recallLastClinic(): FacilitySearchResult | null`. The recalled value is
    `{id, name, address, type: ''}` with no `verification_status`.
  - `signIn` calls `rememberLastClinic` after a successful login. `signOut` does not clear it.
- Modify: `frontend/src/screens/staff/StaffLogin.tsx`: initial `facility` state is
  `recallLastClinic()`. "Change" stays as it is.
- Test: `frontend/src/screens/staff/staff-login.test.tsx`

**Interfaces:**
- Produces: `recallLastClinic()`, as above.

- [ ] **Step 1: Write the failing tests**
  - `opens with the last clinic used on this device`:
    - Seed `localStorage['carepath.staff.lastClinic']`.
    - The picked card shows the name and address, plus the "Change" button (ar copy
      `تغيير`).
    - No search request is made, and no pending tag is shown.
  - `sign-in stores only id, name and address`: after a successful sign-in, the stored JSON
    has exactly the keys `id`, `name` and `address`.
  - `sign-out keeps the last clinic`.
  - `opens empty when the stored clinic is unreadable`: values `'{'` and
    `'{"id":"x","name":1}'`.
  - `Change opens the search`: the input is shown and focused, and the stored value is
    unchanged.

- [ ] **Step 2: Run to verify it fails**

  Run: `cd frontend && npx vitest run src/screens/staff/staff-login.test.tsx`
  Expected: the new tests FAIL.

- [ ] **Step 3: Implement** per the Files list.

- [ ] **Step 4: Run to verify it passes**

  Run: `cd frontend && npm test && npm run typecheck`
  Expected: PASS.

- [ ] **Step 5: Commit**

  ```bash
  git add frontend && git commit -m "feat(staff): sign-in opens with the last clinic used on this device"
  ```

### Task 4: Labels line up, sweep, docs and end-to-end check

**Files:**
- Modify: `frontend/src/styles/admin.css`. `.detail-grid` gets
  `grid-template-columns: var(--detail-label-width, 11rem) minmax(0, 1fr)`, labels may wrap,
  and the phone rule (one column) is kept. Also any CSS the sweep shows is needed.
- Modify: `README.md` Status (operator reload and remembered clinic) and
  `docs/port/PORT-CHECKLIST.md`. If the STF-R12 platform sign-in row says "no refresh token",
  note the change there with ✔ #6 and the test class names.
- Script (scratchpad, not committed): a Playwright sweep and E2E.

- [ ] **Step 1: Write the failing check.** Start the live stack (Postgres, Redis, backend,
  vite). With Playwright, open the clinic review page of a clinic that has a first admin,
  in `en` at 1280×800. Assert that the left edge of the first `dd` in "Submitted details"
  equals the left edge of the first `dd` in "First admin" (`boundingBox().x`, ±1px).
  Repeat in `ar`, comparing right edges.
  Expected: FAIL in en today.

- [ ] **Step 2: Apply the `.detail-grid` rule and re-run.**
  Expected: PASS in en and ar.

- [ ] **Step 3: Sweep.**
  - Screenshot every screen with labels in ar and en, desktop and phone, and view each one:
    - platform: sign-in, clinics, clinic review;
    - staff: sign-in, home, staff admin, invite panel;
    - the patient file.
  - Fix only labels that do not line up, or labels that overlap their values.
  - Ledger each finding and fix, or "none found".

- [ ] **Step 4: End-to-end in Chromium.**
  - **Operator reload:**
    - Sign in, reload, and the clinics list is still shown.
    - Sign out, reload, and the sign-in opens.
    - Set the operator's token `expires_at` in the past by SQL, reload, and the sign-in
      opens.
  - **Staff:** sign in, sign out, and the sign-in page opens with that clinic already
    picked, in ar and en.
  - Save the screenshots in the scratchpad.

- [ ] **Step 5: Update docs, run both suites, commit**

  Run: `mvn -q verify` and `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`
  Expected: PASS.

  ```bash
  git add frontend/src/styles README.md docs/port/PORT-CHECKLIST.md && git commit -m "fix(ui): label lists line up in ar and en; docs for #6"
  ```
