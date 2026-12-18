# Small usability costs (disadvantage #6) — design

Status: approved in conversation on 2026-12-18 ("go for it but make it arabic and english").

## Why

Three small frictions make CarePath feel clumsier than it is:

1. The platform operator is signed out by every page reload.
2. Staff search for their clinic every time they sign in.
3. On the English clinic review page, the "First admin" labels do not line up with the
   "Submitted details" labels above them.

The goal is to remove them **without weakening security** and **in Arabic and English
alike**. Every new line of copy ships in both languages, and the label check covers both
languages, right-to-left and left-to-right, on desktop and phone.

## Goals

- **Operator reload.** A reload keeps the operator signed in while they are active:
  - It works only if they used the app in the last **30 minutes** and signed in less than
    **8 hours** ago.
  - Past either limit they sign in again.
  - Sign out ends the session at once, on the server too.
- **Staff clinic.** The sign-in page opens with the last clinic used on this device already
  picked. A "Change" action lets them pick another.
- **Labels.** The label/value lists on one page share one label width, so the lists line up
  in both languages. A sweep of the screens in ar and en, desktop and phone, fixes any other
  label that does not line up.

## Non-goals

- The unified login (roadmap B1: one identifier field, clinic after the password).
- "Remember me" for longer than the limits above, and any change to the staff 30-day refresh.
- Any change to Cloudflare Access in front of the platform API.
- Redesigning screens. The sweep fixes alignment, not layout or copy.

## Anti-goals (a failure even if it works)

- An operator session that a cross-site request can use or extend.
- A token or password stored anywhere script can read (localStorage, sessionStorage,
  readable cookie, URL).
- Remembering anything on a shared clinic computer beyond what the public clinic search
  already shows.
- English fixed and Arabic broken, or the other way round.

## Approaches considered

**Operator reload**

- **A. Short rotating refresh cookie for the operator (chosen).**
  - Works the same way as the staff refresh cookie, in its own table and its own cookie.
  - Limited by an idle window and an absolute cap.
  - Cost: the platform chain gets its first ambient credential, so `SameSite=Strict` and the
    path scope become load-bearing there, as they already are on the staff chain.
- **B. Keep the token in sessionStorage.** No server work. Rejected: script can read the
  token, which breaks a rule the project already keeps (tokens in memory only).
- **C. Leave it as is and reword the note.** Rejected: it keeps the friction the user asked
  to remove.

**Staff clinic**

- **A. Remember the last clinic on this device, picked on open (chosen).** Frontend only.
- **B. Unified login (B1).** Rejected for now: a large auth contract change that is already
  planned separately.

**Labels**

- **A. One shared label width for `.detail-grid` (chosen).** It is a grid, so it works in
  RTL and LTR alike.
- **B. Merge the two lists into one grid.** Rejected: it breaks the page's sections.

## Design

### 1. Operator refresh (backend)

**Table.** New table `platform_refresh_token` (Flyway V9), separate from `refresh_token`,
whose `user_id` and `facility_id` columns are for staff:

| Column | Notes |
|---|---|
| `id` | |
| `platform_admin_id` | FK `platform_admin` |
| `token_hash` | SHA-256, unique |
| `session_started_at` | |
| `issued_at` | |
| `expires_at` | |
| `used_at` | |
| `revoked_at` | |
| `revoked_reason` | |

It has indexes on the admin and on `expires_at`.

**Limits.** Each token expires at `min(issued_at + access TTL + idle, session_started_at + absolute)`.
- The idle window starts when the access token issued with the token lapses (final review):
  activity until then needs no refresh, so counting from `issued_at` could end the session
  after about 15 idle minutes. The operator is signed out 30 to 45 minutes after their last use.
- Idle is `carepath.security.platform.refresh-idle`, default `PT30M`.
- Absolute is `carepath.security.platform.session-max`, default `PT8H`.
- A rotation carries `session_started_at` forward unchanged, so the 8-hour cap counts from
  sign-in.

**Cookie.** `carepath_platform_refresh`:
- `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/platform/auth`.
- `Max-Age` runs until the token's `expires_at`.
- The token never appears in a response body.

**Routes.**
- `POST /api/v1/platform/auth/login`: unchanged body; it now also sets the cookie.
- `POST /api/v1/platform/auth/refresh`: public route that reads the cookie.
  - Returns `{access_token, expires_in, email}` plus a rotated cookie.
  - `email` is the operator's own, for the header after a reload.
  - On refusal it answers 401 with the existing uniform error and clears the cookie.
- `POST /api/v1/platform/auth/logout`: public route that reads the cookie.
  - Revokes the token if there is one, clears the cookie, and always answers 200.
  - It never says whether a token existed.

**Rules.** These copy the staff rules:
- Only the hash is stored.
- Each token is consumed by one conditional UPDATE.
- A used token presented again, or a lost race, is a replay: every open token of that
  operator is revoked. The revocation commits even though the refresh is refused.
- A refresh re-reads the operator, so an inactive account is refused.

**Audit.** `platform_admin_audit` gets two actions: `LOGOUT` and `REFRESH_REUSE`. A routine
refresh is not audited (it would flood the log). Reuse detection is.

**Rate limits.** Refresh and logout get IP 60/min each, as the staff refresh has.

**Security config.**
- The platform chain adds the two public routes.
- The chain's CSRF comment is rewritten: the only ambient credential is the refresh cookie.
  It reaches only `/api/v1/platform/auth/*` and is `SameSite=Strict`. The refresh response
  is readable only same-origin (strict CORS).
- `AuthorizationCoverageTest` gets the two routes added to its public list.

### 2. Operator session (frontend)

- **On open.** Any `/platform` screen tries the refresh cookie once before showing the
  sign-in. While it tries, it shows a quiet loading state, not the sign-in form.
- **On 401.** A platform call that gets 401 refreshes once and retries. If the refresh fails,
  the operator is signed out.
- **Sign out.** It calls the logout route, then drops the in-memory token.
- **Sign-in note.** The note on the sign-in page that says a reload signs you out
  (`platform.login.reloadNote`) is reworded in ar and en. It now says the session ends after
  30 minutes without use or 8 hours after sign-in.
- The access token stays in memory only.

### 3. Staff remembered clinic (frontend)

- **What is kept.** On a successful staff sign-in, the clinic's `id`, `name` and `address`
  go into localStorage under their own key. Invite acceptance is left out: that page never
  holds the clinic's details and signs out straight away, and the person signs in right
  after. Everything here is already
  public in the clinic search. This key is not cleared on sign-out; the session's
  facility key still is.
- **On open.** The sign-in page opens with that clinic picked, showing its name and address
  and a "Change" action.
  - No review-status tag is shown from the stored copy, which may be stale.
  - "Change" clears the pick on screen and opens the search. The stored clinic is replaced
    only by the next successful sign-in.
- **Bad data.** A clinic that no longer accepts sign-ins is handled by the server's existing
  answers. A stored value that does not parse is ignored.
- Copy for "Change" is reused if it exists, otherwise added in ar and en.

### 4. Labels (frontend)

- **The fix.** `.detail-grid` gets one shared label column: a fixed width that labels wrap
  inside, instead of `max-content`, so every list on a page lines up. The phone layout
  (labels above values) is unchanged.
- **The sweep.** Screenshot every screen in ar and en, at desktop and phone sizes. Fix only
  labels that do not line up, and record what was found.

## What is left to the builder

- Exact label width and loading-state markup, within the rules above.
- Test names, and how the platform refresh test helpers mirror `RefreshCookieIT`.
