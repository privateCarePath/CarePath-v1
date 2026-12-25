# CarePath frontend

React + TypeScript + Vite (roadmap D2). The screens follow the **CarePath Auth** design: staff sign-in and
invite acceptance (served by today's backend), plus the planned sign-in, recovery and patient signup. They're built on the Broadsheet design system from the design canvas.

```bash
npm install
npm run dev        # http://localhost:5173, against the in-memory mock API
npm test
```

## API modes

| Mode | How | What it talks to |
|---|---|---|
| mock (default) | `npm run dev` | `src/api/mock.ts`, an in-memory copy of the auth contract |
| live | `VITE_API_MODE=live npm run dev` | `/api/v1/**` on the backend (proxied to `localhost:8080`) |

A production build refuses to run unless `VITE_API_MODE=live` (`npm run build:live`).
`npm run check:no-mock` fails if mock code reaches `dist/`. CI runs both.

Mock sign-in: `m.hassan`, `CP-4K7T2MW`, `01012345678` or `mona.h@gmail.com` with password
`demo1234` (three facilities); `nour.admin` has one facility. Five wrong passwords lock the
identifier for 15 minutes. Recovery and signup SMS codes are `123456`.

## Where things are

| Path | What |
|---|---|
| `src/styles/broadsheet.css` | Broadsheet tokens and components, copied unchanged from the design canvas |
| `src/styles/auth.css` | Auth screen layout (360px reference, 17px text, 52px touch targets) |
| `src/i18n/messages.ts` | `auth.*` / `signup.*` / `consent.*` / `recovery.*` keys, Arabic (design copy) + English |
| `src/lib/normalize.ts` | Identifier normalization (٠–٩ → 0–9, `+20` → `0`, `cp-` → `CP-`) and S1 format checks |
| `src/api/` | `http.ts` (shared fetch with one refresh retry), `staff.ts`, `clinicAdmin.ts`, `platform.ts`, `patients.ts` (today's API), Track B contract types, live client, mock |
| `src/screens/staff/` | Staff sign-in, invite acceptance, the clinic admin's staff list, the role gate (live build) |
| `src/screens/patients/` | Find a patient, register one (national ID or passport, duplicate warning), the patient file and its edit form (live build) |
| `src/screens/platform/` | Platform console: clinic list, add a clinic, review and decide (live build) |
| `src/components/admin/` | Shared admin parts: header, tabs, table, dialog, invite-link panel |
| `src/styles/admin.css` | Admin screen layout (tables become cards under 860px) |
| `src/screens/` | Login (L1, L2, L4), Recovery (R1–R3), Signup (S1, S1e, S2, S4, S6) (mock build) |

## Contract status

**Live build: staff and platform screens.** `src/screens/staff/` and `src/screens/platform/`
talk to the backend as it is today (A2): `/invite` accepts an invite link, `/staff/login` signs in
to one clinic (`POST /auth/login` with `facility_id`), and `/staff/team` shows a clinic admin the
staff list; `/new-password` takes a password link, `/staff/account` is everyone's own page.
`/staff/forgot-password` asks for a link by email and `/reset-password` takes it, when the server says it can
send email (`GET /auth/options`). A
reload restores the session through the refresh cookie. `/platform` is the platform console. Its
token lives in memory only, so a reload asks
the operator to sign in again. A live build mounts only these and sends every other path to
`/staff/login`. Invite and password links are shown once and never stored (no storage, URL or log).

**Mock build: the Track B design preview.** The screens in `login/`, `recovery/` and `signup/`
follow the design's `AUTH-CONTRACT.md`. They're **proposed**: the backend serves
them only from Track B (B1 unified login, B3 signup + consent). Paths are under `/api/v1`, per the
roadmap's cross-cutting rule. The contract itself says `/api/`.

Not built yet, per the design's BLOCKED markers: L3 login OTP (SMS Sender ID), S3 ID photos
(data residency) and S5 passkey (optional, smartphone only). S1e is built so the signup flow
runs end to end, but it needs the same SMS provider as L3.

## Content Security Policy

The backend serves the SPA shell under a `'self'`-only CSP (`SecurityConfig.shellContentSecurityPolicy`).
To stay inside it:

- Fonts are bundled from `@fontsource` (`src/styles/fonts.ts`), not loaded from Google Fonts.
- `build.assetsInlineLimit: 0`: no `data:` URIs, which `font-src 'self'` would block.
- No inline `<script>`, no `<style>` elements, no `style={{…}}` props: use classes.
- `src/csp.test.ts` fails if `index.html` gains an external origin or inline script.

The one exception is Cloudflare Turnstile (below): with it on, `https://challenges.cloudflare.com`
joins `script-src` and `frame-src`, and nothing else changes.

`npm run build:live && npm run preview` serves the build with the same CSP header, so violations
show up in the browser console before deploy. If you change the policy, change it in both
`src/shellCsp.ts` and `SecurityConfig`. `src/turnstile.test.tsx` and `ShellCspTurnstileTest`
pin the same literal strings, so a one-sided change fails a test.

## Cloudflare Turnstile

Sign-in, recovery and signup are protected by Turnstile when the build sets a site key:

| Side | Setting |
|---|---|
| frontend build | `VITE_TURNSTILE_SITE_KEY=<site key>` |
| backend | `TURNSTILE_ENABLED=true` (admits the widget origin to the shell CSP) |

Set both or neither. A key without the backend switch gets the script blocked by the CSP (the form
then says it couldn't verify the browser). The switch without a key shows no widget, and once A2's
filter is in, every protected call is refused.

- `src/components/Turnstile.tsx` (`useTurnstile`) renders one explicit widget per form, removes it
  on unmount (StrictMode-safe) and gates the submit button until a token arrives.
- The live staff forms send a token under their own action: `staff-login`, `accept-invite`,
  `staff-forgot` and `staff-reset`.
- The token goes in `X-Turnstile-Token` on the three entry points of the design preview: `POST /auth/login`,
  `/auth/recovery/request` and `/signup/start`. The two resend buttons call the same endpoints, so
  they get a widget too.
- Tokens are single-use and expire after 5 minutes: the widget is reset after every request, and an
  expired token disables the form until the widget refreshes it.
- Local dev: `VITE_TURNSTILE_SITE_KEY=1x00000000000000000000AA npm run dev` uses Cloudflare's
  always-pass test key. With a key set, the mock refuses protected calls that carry no token, as the
  backend will.
