# CarePath frontend

React + TypeScript + Vite (roadmap D2). The first screens are the **CarePath Auth** design: sign-in,
recovery and patient signup. They're built on the Broadsheet design system from the design canvas.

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
| `src/api/` | Contract types, live client, mock |
| `src/screens/` | Login (L1, L2, L4), Recovery (R1–R3), Signup (S1, S1e, S2, S4, S6) |

## Contract status

The endpoints come from the design's `AUTH-CONTRACT.md`. They're **proposed**: the backend serves
them only from Track B (B1 unified login, B3 signup + consent). Paths are under `/api/v1`, per the
roadmap's cross-cutting rule. The contract itself says `/api/`.

Not built yet, per the design's BLOCKED markers: L3 login OTP (SMS Sender ID), S3 ID photos
(data residency) and S5 passkey (optional, smartphone only). S1e is built so the signup flow
runs end to end, but it needs the same SMS provider as L3.

## Content Security Policy

The backend serves the SPA shell under a `'self'`-only CSP (`SecurityConfig.SHELL_CONTENT_SECURITY_POLICY`).
To stay inside it:

- Fonts are bundled from `@fontsource` (`src/styles/fonts.ts`), not loaded from Google Fonts.
- `build.assetsInlineLimit: 0`: no `data:` URIs, which `font-src 'self'` would block.
- No inline `<script>`, no `<style>` elements, no `style={{…}}` props: use classes.
- `src/csp.test.ts` fails if `index.html` gains an external origin or inline script.

`npm run build:live && npm run preview` serves the build with the same CSP header, so violations
show up in the browser console before deploy. If you change the policy, change it in both
`vite.config.ts` and `SecurityConfig`.
