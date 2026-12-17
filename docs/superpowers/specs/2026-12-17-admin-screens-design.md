# Admin screens (platform + clinic) — design

Status: approved 2026-12-17 · roadmap A9 (frontend port) plus small A1/A2 backend additions

## Why

Today a clinic can only be set up with hand-written API calls: the platform admin
onboards and verifies it with `curl`, and a clinic admin has no way to invite
staff. These screens let a clinic go from "new" to "staff signed in" entirely in
the browser, the way it really happens in Egypt: the clinic admin is usually the
owner doctor, on a phone, in Arabic; invite links travel by WhatsApp or face to
face (no email or SMS provider yet, D14); receptionists come and go.

## Goals

- **Platform admin** (`/platform`): sign in, see every clinic by status, add a
  clinic, review it against its documents, verify / reject / suspend, re-send the
  first admin's invite, see each clinic's decision history.
- **Clinic admin** (`/staff`, when the session holds ADMIN): staff list, pending
  invites, invite staff (several roles at once), remove access, cancel or resend
  an invite.
- **Looks like the product**, not a form: the same visual language as the design
  canvas "CarePath SaaS frontend design" (`CarePath.dc.html`: *Facility
  applications* queue and review page for the platform operator; *Staff* page with
  Active / Invites tabs for the clinic admin).

## Non-goals

- Doctors', nurses' and receptionists' workspaces (patients, visits: A4–A6). They
  keep the signed-in placeholder.
- Email or SMS delivery, password reset (D15), staff approval queue (D11).
- Doctor credential review ("توثيق الأطباء" in the canvas): A10.
- Editing a clinic's details or a staff member's roles after the fact (B7).

## Anti-goals

- Any screen that works only because the UI hides a button: every rule stays on
  the server (`@PreAuthorize`, tenant scope, `LAST_ADMIN`, facility gate).
- An invite link kept anywhere after it's shown (no localStorage, no URL, no log).
- Patient data on any platform screen.

## Approaches considered

| | Approach | Trade-off | Chosen |
|---|---|---|---|
| A | Extend the existing React app: new routes, `staff.ts`-style clients, Broadsheet styles | One build, one CSP, one i18n file; the screens share the auth shell | **Yes** |
| B | Separate admin app (own Vite build) | Isolates platform code, but two of everything: build, CSP, deploy, i18n | No |
| C | Server-rendered admin pages in Spring | No JS for the platform, but a second UI stack and a second CSP | No |

## Visual design (from the canvas)

- **App shell**: a header bar on `--color-bg` with a 1px divider. Start side:
  brand ("CarePath" in the serif + heart mark; the platform shows "منصّة CarePath ·
  سجل المنشآت"), then nav items with icons, the current one on an accent-tinted
  pill. End side: language switch (العربية / English), the person's initials in a
  round badge, name and role + clinic in small muted text, and sign-out.
- **Page head**: serif page title (Amiri in Arabic, Source Serif in English), a
  one-line muted intro, and the page's primary button on the end side (accent,
  with icon). Under it, **status tabs** with count chips (the current tab gets an
  accent underline and a filled accent chip), sitting on a full-width divider.
- **Tables**: accent-coloured small column heads, 1px row dividers, the first
  column bold (clinic name) or a link (person name) with the specialty under it in
  muted text, dates as "14 فبراير 2023", row actions at the end as a ghost link
  ("عرض") and an outlined small button ("إزالة"). On phones (< 860px) each row
  becomes a stacked card with `data-label` captions.
- **Review page**: back link "← كل الطلبات", the clinic name as the serif title
  with an outlined status tag, a muted "عيادة · طلب رقم …" line; decision buttons
  on the end side (outlined "رفض الطلب" in accent-2, filled "توثيق المنشأة"). Body:
  "الطلب المقدَّم" as a label/value grid, and a surface panel for the action log.
- **Invite cards**: one surface card per pending person: role(s) in bold, a status
  tag ("لم تُقبل" / "منتهية"), "أُرسلت … · صالحة حتى …", then actions: copy link,
  WhatsApp, QR, and text-style "ألغِ الدعوة" in accent-2. Above the list, an
  accent-100 notice: "الرسائل غير مفعّلة بعد … انسخ رابط كل دعوة وأرسله بنفسك".
- **Side panel / dialog**: adding staff opens a surface panel beside the table on
  desktop and a full-screen sheet on phones; destructive actions open the existing
  `.dialog` with a reason field.
- **Icons**: a handful of inline SVGs (users, staff badge, gear, link, WhatsApp,
  QR, check-shield, arrow) in one module, drawn at 20px with `currentColor`.
  No icon font or CDN: the shell CSP is `'self'` only.
- **Realistic empty, loading and error states** for every list: skeleton rows
  while loading; "لسه مفيش …" with the primary action when empty; a retry line on
  error.

## Screens and behaviour

### Platform (`/platform`)

- **Sign in** (`/platform/login`): email + password, the same auth card as staff
  sign-in. The token is kept in memory only; a reload asks to sign in again (the
  platform realm has no refresh cookie). In production the whole `/platform` path
  and `/api/v1/platform` sit behind Cloudflare Access.
- **Clinics** (`/platform`): tabs Pending · Verified · Rejected · Suspended with
  counts. Columns: clinic, type, licence number, phone, first admin (status:
  "Invite sent", "Invite expired", "Joined"), added on. Row → review page.
  Primary button "إضافة منشأة".
- **Add clinic** (dialog/sheet): type (clinic / hospital), name, address,
  phone (`^0\d{8,10}$`), Ministry of Health licence number, first admin's name
  and email, and "يعمل كطبيب في المنشأة أيضًا" with specialty. On success: the
  invite panel (below) and a link to the new clinic's review page. The admin can't
  accept until the clinic is verified (the backend refuses with
  `FACILITY_NOT_VERIFIED`), and the panel says so.
- **Review** (`/platform/clinics/:id`): the submitted details, the first admin
  (name, email, invite status and expiry), a verification checklist ("رقم الترخيص
  اتراجع مع الوزارة", "اتكلمنا مع المالك على تليفون المنشأة", "العنوان اتأكد") that
  enables "Verify" once all three are ticked (a reminder, not stored), reject with
  preset reasons + free text, suspend with a confirmation and optional reason,
  "Re-send invite" while the first admin hasn't joined, and the decision history.

### Clinic admin (`/staff`)

- Header nav: Staff (admins only) and the signed-in name/role. Non-admins see the
  existing placeholder.
- **Active tab**: one row per person (grants grouped by person), roles as tags
  ("مسؤول · طبيب"), specialty, joined date, "إزالة".
- **Remove** dialog: preset reasons ("ساب العيادة", "اتغيّر دوره", "حساب مش بتاعه")
  + free text; revokes each of the person's roles, the ADMIN grant last. The
  server's `LAST_ADMIN` refusal reads "لازم يفضل مسؤول واحد على الأقل في العيادة".
- **Invites tab**: the cards above, grouped by person; "expires in X hours";
  Resend (new link, old one stops) and Cancel.
- **Invite staff** panel: name, email, roles (checkboxes: Admin, Doctor, Nurse,
  Receptionist; specialty required when Doctor is ticked).
- **Invite link panel** (shared by both realms): the link in a read-only LTR field,
  Copy, "ابعت على واتساب" (`https://wa.me/?text=…` opened in a new tab with
  `noopener`), "اعرض QR" (rendered locally to a `<canvas>`), and "الرابط بيشتغل مرة
  واحدة وصالح لحد …". Closing the panel drops the link from memory.

## Backend additions

All under existing patterns: DTOs only, `@PreAuthorize` on every route (and a line
in `AuthorizationCoverageTest`), tenant scope, fixed error codes, tests first.

1. **Onboard** (`POST /api/v1/platform/facilities`): accept `license_number`
   (max 100) and `first_admin.also_doctor` + `first_admin.specialty`; when
   `also_doctor`, a second PENDING `DOCTOR` grant is created with the ADMIN one
   (both activate on acceptance, as `activatePending` already does).
2. **Clinic list / summary**: add `phone` and `first_admin_status`
   (`INVITED`, `INVITE_EXPIRED`, `JOINED`, `NONE`).
3. **Clinic detail** `GET /api/v1/platform/facilities/{id}`: summary + first admin
   (name, email, status, invite expiry) + decision history from
   `platform_admin_audit_log` (action, at, reason; no admin emails).
4. **Re-send first admin invite** `POST /api/v1/platform/facilities/{id}/first-admin/invite`:
   only while that admin hasn't joined (`409 USER_ALREADY_ACTIVE` otherwise);
   audited as a new action `REINVITE` (migration `V6` widens the CHECK).
5. **Invite staff** (`POST /api/v1/users/invite`): `staff_type` becomes
   `staff_types` (1–4 distinct); one PENDING grant per type.
6. **Pending invites**: add `user_id` and `invite_expires_at`, so the UI can
   resend and show the expiry.
7. **Roster**: add `user_id` so the UI can group a person's grants reliably.

## Deploy

- `deploy/cloudflare/access.tf`: the platform Access application also covers
  `${api_host}/platform` (the SPA path), so the Access cookie exists before the
  page calls `/api/v1/platform`.

## Builder's calls (not decided with the user)

- Platform session in memory only, no refresh: re-sign-in on reload.
- QR via the `qrcode` npm package to a canvas (no `data:` image, CSP-safe).
- WhatsApp sharing is a plain `wa.me` link; the message text is fixed and names
  the clinic, the link and the expiry. Nothing is sent by CarePath.
- Clinic admin detection reads `staff_types` from the access token's payload for
  display only; the server decides.
- English copy mirrors the Arabic; Arabic stays the default.

## Testing

- Backend: integration tests per addition (happy path, wrong realm, another
  tenant → 404, validation), migration test for `V6`.
- Frontend: Vitest + Testing Library for each screen against `test-backend`
  fakes: tabs and counts, add-clinic validation, checklist gating, reject reason
  required, invite with several roles, grouped roster, LAST_ADMIN message,
  invite-link panel (copy, WhatsApp URL, QR renders, no storage).
- End to end in Chromium against the real backend: platform adds and verifies a
  clinic → owner accepts → owner invites a receptionist → receptionist accepts and
  signs in → owner removes them. Screenshots in Arabic and English, desktop and
  phone.
