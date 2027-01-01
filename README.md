# CarePath

A shared medical record for clinics and their patients. Doctors record visits at
their facility; patients see their own history and can confirm or dispute it.

| Part | Stack | Where |
|---|---|---|
| Backend | Java 21, Spring Boot 4.2, PostgreSQL 16 (Flyway), Redis | `src/`, `pom.xml` |
| Frontend | React 18, TypeScript, Vite | `frontend/` |
| Edge | Cloudflare free plan (WAF, Tunnel, Turnstile) as Terraform | `deploy/cloudflare/` |
| Server | Docker Compose on one small VPS | `deploy/server/` |

## Run it for development

```bash
docker compose -f docker-compose.dev.yml up -d     # Postgres + Redis
mvn spring-boot:run                                 # backend on :8080 (dev profile)
cd frontend && npm install && npm run dev           # frontend on :5173, mock API
cd frontend && VITE_API_MODE=live npm run dev       # frontend against the backend
```

Tests: `mvn verify` (integration tests need Docker) and, in `frontend/`,
`npm test && npm run typecheck`.

## Run it on a server

See [`deploy/server/README.md`](deploy/server/README.md): one VPS, five containers,
no open ports, encrypted nightly backups, roughly €5–10 a month.

## Status

Built: facilities and staff (A1), staff and platform login (A2), the clinic ID
check, patients and the access log (A3, A4), and the screens a live build serves:
- `/invite`: set a password from an invite link.
- `/new-password`: choose a new password from a link an administrator of the clinic
  made. The link works once, for 24 hours (`PASSWORD_LINK_TTL`, default `PT24H`), and
  signs that person out everywhere else when it is used.
- `/staff/account`, from the name in the top bar: everyone's own details at the clinic,
  changing their password, and confirming their email with a 6-digit code. A doctor also
  sends their syndicate registration number here, and reads what CarePath decided.
- `/staff/forgot-password` and `/reset-password`: staff whose email is confirmed get a
  new-password link by email. It works once, for one hour. The answer is the same for an
  email nobody has. Only when the server can send email: see "Email" in
  [`deploy/server/README.md`](deploy/server/README.md).
- `/staff/login`: choose the clinic, then email and password. The device
  remembers the last clinic used (its name and address, never the email), so the
  next sign-in opens with it picked and a Change button to pick another.
- `/staff/today`: where doctors, nurses and receptionists land. A doctor's day: who is inside and who is next, in large
  type, with a button that calls the next one; then the list of who is booked, waiting, with the doctor and finished,
  each with a number, an optional time and one button for the next step. **Patient arrived** takes someone who walks in:
  their file or a new one, the doctor, and the number to tell them. The list is read every 20 seconds, and says from
  when it is if it can't be. A doctor sees which turns ended without a visit; nobody else is told. Reception and nurses
  see every doctor's list; a doctor who is nothing else sees only their own. A patient with a file is booked from
  it, a new caller by name and mobile, and gets a file with their ID on arrival. Appointments are moved, cancelled,
  restored or marked "did not come", never deleted. When the doctor records the visit, the appointment is done.
  A doctor has one patient with them at a time, and a patient waits for one doctor at a time. Arriving and being called
  need the doctor's licence to be verified. Every step is kept, with who and when.
  The clinic's day ends at 05:00, so an evening clinic keeps its list past midnight. Two patients can be given the
  same time, and nobody is reminded: there is no SMS.
- `/staff/patients`: for doctors, nurses and receptionists, find a patient by
  national ID, file number, or name plus mobile, birth date or sex (always a
  list), and register a new one by national ID (birth date and sex read from the
  number) or by passport, with a duplicate warning that can be confirmed past.
  `/staff/patients/{id}` opens the file: details, an edit form and, for
  doctors, the visits. A doctor can print one visit for the patient, unless it is
  hidden from them or withdrawn. A doctor whose licence isn't verified can read, but not
  record or correct a visit, reply to a report as a doctor, give a portal link or link two
  files (`403 DOCTOR_NOT_VERIFIED`). At the top of the file, doctors and nurses see the
  allergies: what the patient is allergic to, "No known allergies" once somebody asked, or that
  nothing is written, which doesn't mean none. Both add; only a verified doctor corrects or removes, with a
  reason, and nothing written is lost. The window that records a visit shows them too. Patients under 21 are refused in this version.
  Where sharing is on (`RECORD_SHARING`), a verified doctor can ask for the patient's record from other clinics: the
  patient scans a code and agrees on their phone, and the record opens by itself at `/staff/patients/{id}/other-clinics`,
  read-only, for 24 hours. It leaves the screen when the patient stops it, when that can't be checked, or after
  5 minutes without a touch.
- `/staff/team`: for a clinic admin, the staff list (active people, open invites and
  former staff; invite by link, WhatsApp or QR code, resend, cancel, remove with a
  reason, invite someone who left again with the same email). `/staff/team/{personId}`
  opens one person: their roles, a doctor's licence state (never the number), how many visits
  they recorded, and a new password link. Removing a person
  is one step on the server: all their roles and any open invite go together or
  not at all, and it is refused (`409 LAST_ADMIN`) if no other active admin
  would remain, even when two admins remove each other at the same moment.
- A clinic still waiting for review is not a dead end for its owner: its admins
  can accept their invite, sign in and use the Staff page (a banner says since
  when the clinic has waited, and the sign-in search tags it "Waiting for
  review"). Everyone else, and every other page, waits for verification: other
  staff get `403 FACILITY_NOT_VERIFIED` and their link keeps working, and
  verifying gives each open invite a full 72 hours from then.
- `/portal`: a patient reads what the clinics linked to their account have written: their visits,
  and their allergies clinic by clinic (without who wrote them or why one changed), and who opened
  their file. They can confirm or report a visit and download their visits as a PDF. `/portal/share` is
  behind the doctor's code: who asks, which clinics, until when, and "I agree" or "No". `/portal/sharing` lists who can
  see their record, when it was opened, and Stop. To show it on a laptop and a phone: [`deploy/demo`](deploy/demo/README.md).
- Every patient read and write leaves an append-only access-log row; a clinic
  admin reads a file's log, by its number, at `/staff/access`
  (`GET /api/v1/clinic/access-log`).
- `/platform/doctors`: the operator checks doctors' syndicate licences: who waits, a page for
  each with the clinic's phone, the syndicate's search and any other login with the same number.
  Verifying needs two ticks; rejecting and withdrawing need a reason, which the doctor reads.
  How to do it: "Checking doctors" in [`deploy/server/README.md`](deploy/server/README.md).
- `/platform`: the platform console (add a clinic and its first admin, check the
  licence, verify, reject, suspend, resend the first admin's invite). A clinic
  needs a licence number and a phone; a licence already held by a pending,
  verified or suspended clinic is refused (`409 FACILITY_LICENSE_EXISTS`, naming
  that clinic), whatever its spaces, dashes, case or Arabic-Indic digits.
  Verifying needs the three checks (licence, phone, address), which are recorded
  with the decision; reinstating a suspended clinic needs none. A reload keeps
  the operator signed in: a rotating refresh cookie (HttpOnly, Secure,
  SameSite=Strict, scoped to `/api/v1/platform/auth`) ends after 30 minutes
  without activity or 8 hours after signing in, and a replayed token ends every
  session of that operator. In
  production it sits behind Cloudflare Access; see
  [`deploy/cloudflare/README.md`](deploy/cloudflare/README.md).

The Track B screens (one-identifier login, recovery, signup) appear only in mock
mode, as the design preview, until the backend serves that contract (B1, B3).
The plan and its decisions are in [`docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md`](docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md);
what is left out of the first version on purpose is in [`docs/LATER.md`](docs/LATER.md).

Known gap: only the code and the link for a forgotten staff password are emailed. Invite links are
still copied and sent by hand (WhatsApp, QR code or copy).

## Changing CarePath

- **Fresh review:** every pull request is reviewed by a fresh reviewer agent before it is
  marked ready. Its findings are in the PR's "Fresh review" section. The rules are in
  [`CLAUDE.md`](CLAUDE.md).
- **API contract:** `docs/api/contract.txt` lists every request and response shape. CI fails
  when the code changes without it. Regenerate it on purpose with
  `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`.
- **One setting only the owner can change.** On GitHub:
  1. Open Settings → Rules → Rulesets → New ruleset → New branch ruleset.
  2. Name it `main`, set Enforcement to Active, and under Target branches add the default
     branch.
  3. Turn on "Require a pull request before merging", with required approvals at 0. GitHub
     never lets an owner approve their own PR; the fresh review stands in for a second
     reviewer.
  4. Turn on "Require status checks to pass" and add `verify`, `frontend` and `images`.
  5. Turn on "Block force pushes", then save.
