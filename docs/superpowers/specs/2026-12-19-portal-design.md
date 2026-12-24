# Patient portal (A7): design

Date: 2026-12-19. Status: approved by the owner on 2026-12-19 ("sounds right, desk gives
access"); the amendments below were approved on 2026-12-23. Roadmap row A7, PORT-CHECKLIST
§9 (and the portal rows of §1 and §6 moved here by D16).

## Amendment, 2026-12-23: one clinic's desk can't open another clinic's visits

The approved version let any linked clinic's desk issue a new setup link that took over
the whole account. The card check is a number typed by staff, so one dishonest or
careless desk that knows a patient's number could have read that patient's visits from
every other clinic. Three changes close it:

1. **A setup link opens only the issuing clinic.** The clinic is linked when the patient
   finishes setup, not when the link is given. Finishing setup also unlinks every other
   clinic. A patient who forgot their password asks each other clinic to link them again.
2. *(Replaced by "The patient signs in to add a clinic", below.)* **Linking an existing
   account asks the patient first.** The desk sees the account's
   masked email ("m•••@gmail.com") and asks whether it is theirs. If it isn't, or they
   forgot the password, the desk gives a new setup link.
3. **A clinic sees only its own state:** no access, link given, or linked. It learns that
   an account exists elsewhere only after the card check.

## After the fresh review, 2026-12-23

Changed in PR 1, following point 3 above (the owner has been told):

- **Another clinic's card check has no name or date.** The desk sees "ID verified" only; the
  clinic and date appear only for a check done at this clinic. In the portal they appear only
  when that clinic is linked. Which clinic treats a person can itself be health information.
- **The patient's name in the portal** comes from the newest linked clinic's file, not from
  `person.full_name`, which another clinic may have typed.
- **Finishing setup ends access tokens at once**, not after up to 15 minutes. The token
  carries the account's `credential_version`.
- **A sign-out that didn't reach the server says so**, and a reload doesn't sign back in.

Settled by "The doctor hands over the link", below: a receptionist could open a setup link
themselves and, once PR 2 ships, read visits that only doctors may read.

## The patient signs in to add a clinic, 2026-12-23

Approved by the owner ("yes, build the sign-in fix"). It replaces point 2 of the first
amendment.

**The hole.** A masked email proves nothing: emails aren't verified, so a dishonest desk that
knows a patient's number could set up the account with a look-alike email. At another clinic
the patient would say "yes, that's mine", and that clinic's visits would open to the wrong
person.

**The rule now.** Only someone who holds the account's password, or who takes the account over
with a new one, can add a clinic to it.

1. The clinic always gives a one-time link after the card check (the desk in PR 1, a doctor from
   PR 2). Nobody there is asked about, or told of, an account the patient already has.
2. The link's page asks whether the patient the link is for already has a portal account.
   - **Yes:** the patient signs in. The clinic is added, every other clinic stays, and other
     devices stay signed in.
   - **No, or can't sign in:** the setup as before. It ends every session and disconnects every
     other clinic.
3. An impostor's account gains nothing. The patient can't sign in to it, so they choose
   "no", which ends the impostor's sessions and disconnects the impostor's clinic.

Approaches:

- **The patient signs in on the link's page** (chosen). One extra step for a patient who
  already has an account.
- **Keep the desk question.** Quicker, but the hole stays.
- **Verify emails first.** Needs an email provider, which doesn't exist yet (D15), and still
  leaves the desk deciding.

What this doesn't stop: a dishonest desk can still give itself a link and use it. That
disconnects the patient's other clinics and replaces the password, but opens no other
clinic's visits.

## The doctor hands over the link, 2026-12-23

The owner chose this ("the doctor hands over the link"). It ships in PR 2, together with the
visits it protects.

**The hole.** Only doctors read visits. The desk that checks the card also saw the patient's
one-time link, so whoever sat there could open it, choose a password and read the visits.

**The rule now.** Two people, two steps:

1. **The desk checks the card** (RECEPTIONIST, ADMIN). It gets no link, only "The card matches".
2. **A doctor of the same clinic gives the link** (DOCTOR), within 24 hours of that check. The
   link shows once, on the doctor's screen, as a QR code the patient scans and as text to copy.

Details, each my call and open to change:

- **24 hours.** The check and the visit happen on the same day, and a clinic may work past
  midnight. After that the desk checks the card again.
- **Only this clinic's newest check counts, and it must have matched.** A wrong number typed
  after a good check blocks the link until the card matches again. Another clinic's check never
  counts, and never blocks.
- **An administrator who isn't a doctor can't see the link.** They already can't read visits.
- **One person with both roles does both steps.** A one-doctor clinic works: the owner is
  ADMIN and DOCTOR.
- **A forgotten password takes the same two steps.** This is the cost the owner accepted: a
  patient who forgot theirs has to go through a doctor.
- **Access given the old way ends when PR 2 is released.** Those links were on a desk's screen,
  and an account made from one would start to show visits. `V13` cancels every unused link and
  disconnects every clinic. It also signs every patient out: a session left open in the desk's
  browser would show the visits as soon as the patient used a doctor's link. Accounts and
  passwords stay: the patient signs in from a doctor's link and the clinic is back.
- **Who is recorded.** The desk's check stays in `identity_verification` with who did it. The
  `LINK_PATIENT_ACCOUNT` row now names the doctor.

Approaches:

- **The doctor hands over the link** (chosen). No new service, and only someone who may already
  read the visits ever sees the link.
- **Send it to the patient's phone by SMS.** Needs an SMS provider, which doesn't exist yet, and
  a desk can change the phone number first.
- **Keep the link at the desk and accept the risk.** Nothing to build, but reception could read
  visits.

What this doesn't stop: a doctor can open the link themselves. They can already read that
clinic's visits, and the link opens no other clinic's. An administrator can also give someone
the doctor role; that is recorded as a staff grant.

## Why

Patients should see their own visits, from every clinic that treats them, without
calling the clinic. This is also the base for the next piece, review and dispute (A6):
a patient confirms or disputes a visit from the portal, so the portal comes first.

The portal must never show one person another person's record. Patients don't verify
anything online, so the card check at a clinic desk is the proof that the account
belongs to the person whose file it shows.

## Goals

- A clinic gives a patient portal access after checking their national ID card: the desk
  checks the card (D17), then a doctor hands over the link.
- The patient finishes setup from a one-time link (email and password) and signs in.
- The patient sees, read-only, every visit they're allowed to see from every clinic
  linked to them.

## Non-goals

- Self-registration on the website. The old repo had it; the mock signup screens (B3)
  stay mock-only until there's an SMS provider (`docs/LATER.md`).
- Forgot-password by email (D15). A patient who forgets gets a new setup link from a
  doctor, after a desk checks their card.
- The patient's own access log (§6 `GET /portal/access-log`, AUD-R8; ported later, see
  [`2026-12-24-patient-access-log-design.md`](2026-12-24-patient-access-log-design.md)), the insurance
  facilities list, PDF export (A8), and review and dispute (A6).
- Portal access for patients registered by passport. The card check needs a national
  ID. Noted as a limit.
- Suspending a patient account. Nothing would set the status. A clinic's tool is
  unlinking.

## Anti-goals (a failure even if it works)

- Any path where an account sees a patient file without a desk card check at that
  file's clinic.
- A setup link in front of anyone who may not read that patient's visits, except the patient.
- A national ID, or any part of one, in a column, log, URL, response or `toString`.
- A setup link from one clinic that opens another clinic's visits.
- A setup link that keeps working after use, after a newer link, or after it expires.
- A patient token accepted by a staff or platform endpoint, or the reverse.

## Approaches considered

1. **The patient registers on the website; the desk links later** (the old repo). It
   needs a public form, a captcha, uniform answers so no one can test which ID numbers
   are registered, and unverified accounts that wait for a visit. It also needs
   forgot-password by email, which doesn't exist yet.
2. **The clinic gives access** (chosen by the owner). After the desk's card check, the
   doctor hands over a one-time setup link. There's no public sign-up, no unverified
   accounts, and the clinic doubles as password reset. The cost: the patient must be at
   the clinic once.
3. A desk-printed one-time code instead of a link. This is the same as 2 with a worse
   handover, and it would need a code-entry screen. Dropped.

## How it's split

Two pull requests, each one branch and one plan:

- **PR 1: access and sign-in.** The ID check and portal access at the desk, account
  setup, sign-in, the session, and a portal home that shows the identity line and the
  linked clinics.
- **PR 2: visits in the portal.** The doctor's handover, then the visit list and visit
  detail, with patient audit rows. One PR, because visits must not ship before the handover.

## What people see

### Desk (patient file, staff app)

A **Portal access** section on the patient file, next to the existing details:

- The badge: "ID verified · <clinic> · <date>", "ID verified" when another clinic checked the
  card, or "Not verified". Never digits.
- This clinic's state: "No portal access", "Setup link given, not used yet (expires
  <time>)", or "Portal access active".
- **Check ID card** (RECEPTIONIST, ADMIN). It opens a dialog: "Type the number on the
  patient's ID card." The server checks the card (the same rules as
  `IdentityVerificationService.verifyAtClinic`). A match says "The card matches. The doctor can
  now give the patient their link." No link is shown.
- While a check is good, everyone sees "Card checked. A doctor can give the link until <date and
  time>."
- **Give portal link** (DOCTOR), only while a check is good. It opens a dialog that says the
  patient should be with the doctor and that a new link cancels the last one. **Show the link**
  creates it and shows it **once**: a QR code to scan, the link with a copy button, and its expiry
  (72 hours). Closing the dialog loses it. It's the same whether or not the patient already has an
  account, and it's how a forgotten password is replaced.
- Without a good check, a doctor reads "To give a link, reception checks the patient's ID card
  first."
- For a passport patient, everyone reads "Portal access needs an Egyptian national ID card. It
  isn't available for passport patients yet." There is nothing to check and no link to give.
- The dialog says that a new password disconnects the patient's other clinics until each gives
  them a new link.
- **Remove portal access** (ADMIN only, with a required reason). It unlinks this
  clinic and cancels its open setup link. The account keeps existing and still sees its other clinics. A screen is
  included because unlinking is the clinic's only tool when access was given in error.
- Card-check failures show the existing messages: the number doesn't match this
  patient, the number belongs to another patient, or the rate limit. Nothing links.

When a doctor corrects a visit the patient can see, a line under the reason says "The patient can
read this reason in the portal."

### Patient (portal, its own pages under `/portal`)

- `/portal/setup#token=…`: first it says whose link it is and asks whether that patient already has an account. **Yes**
  opens a sign-in that adds the clinic. **No, or I can't sign in** opens "Set up your
  CarePath account": email, password, and password again. The token comes from the fragment and is cleared from the address bar
  once read, like `/invite`. On success the patient is signed in and taken to
  `/portal`. Back from a form returns to the question. An expired, used or replaced link says it
  no longer works: sign in if it was already used, otherwise ask the clinic for a new one. The token
  is kept only in memory, so after a reload the page asks for the link again and doesn't call it dead.
- `/portal/login`: email and password. One message for every failure.
- `/portal` (home):
  - "Your identity was verified on <date> at <clinic>."
  - The clinics linked to them.
  - PR 1 shows "Your visits will appear here." PR 2 replaces it with the visit list.
  - Sign out.
- PR 2, the visit list, on the home: newest first, across linked clinics. Each visit shows the
  date, clinic, doctor and specialty, with the diagnosis on the row, or "Open the visit to read
  the doctor's notes" when there is no diagnosis. A correction sits under
  the visit it corrects, marked "Correction" with its reason, the same nesting as the
  staff view. Voided visits, and visits the doctor marked not visible to the patient,
  are left out. A correction whose visit was voided is listed on its own, as staff see it.
- PR 2, visit detail (`/portal/visits/:id`): the full visit, with diagnosis, notes and
  department, and each correction in full. A visit that isn't the patient's to see says it isn't
  available, with a way back to the list.
- Visit times are shown in Cairo time, wherever the patient is.
- Every screen is in Arabic and English, checked right to left and left to right.

## Rules

| # | Rule |
|---|------|
| POR-1 | A person has at most one portal account (`patient_account.person_id` unique). The account holds no national ID; its person holds the fingerprint. |
| POR-2 | A setup link is given only by an active DOCTOR of the patient's clinic, and only while that clinic's newest card check of the person matched and is under 24 hours old. Otherwise `PORTAL_CARD_CHECK_NEEDED` (409). The card is checked by RECEPTIONIST or ADMIN, whose answer never contains a link. A failed check creates, links and issues nothing. The failed check's own `identity_verification` row (MISMATCH or IN_USE) stays, as today. |
| POR-3 | A link is created when the patient finishes setup from this clinic's setup link, or signs in from that link. A link joins an account to one clinic's patient row whose `person_id` is the account's person. There's at most one active link per patient row. Unlink is soft: `unlinked_at`, a reason, and who (empty when a setup did it). |
| POR-4 | Setup tokens: only the SHA-256 is stored; 72 hours (the invite TTL); single use; issuing a new one supersedes the open one; at most one open per account. The raw link is returned once, `Cache-Control: no-store`, and never logged. |
| POR-5 | Finishing setup sets the email and password, makes the account ACTIVE, revokes every refresh token of the account, links the issuing clinic, unlinks every other clinic, and signs the patient in. The email is unique across patient accounts (lower-cased). A taken email is refused with its own code, which is acceptable because only the holder of a clinic's link can ask. |
| POR-5a | Signing in from a setup link adds the issuing clinic and uses the link up. It unlinks nothing and ends no session. The email and password must be those of the account the link was given for. A wrong email, a wrong password and an unfinished account get the same 401, count toward the same lockout as sign-in, and leave the link usable. The page says whose link it is, because the person holding the phone may have an account of their own: signing in to that one gets the same 401. |
| POR-6 | Sign-in: unknown email, wrong password and an account not yet set up get the same answer and the same timing (dummy BCrypt, AUTH-R9). Lockout uses `LoginAttemptService` with a patient-realm key. It's rate-limited per IP plus email and challenged by Turnstile like staff sign-in. |
| POR-7 | The patient realm: a JWT with its own key id and audience (`patient-1`, `carepath-patient`), subject type PATIENT, carrying the account id. A rotating refresh token in its own table (like `platform_refresh_token`), with replay revoking every token of the account. The cookie is `carepath_portal_refresh`, path `/api/v1/portal/auth`, HttpOnly, Secure, SameSite=Strict. |
| POR-8 | Realm separation: a patient token is refused on every staff and platform endpoint, and staff and platform tokens on every portal endpoint (SEC-R4). |
| POR-9 | Portal reads go through the account's active links only, never the tenant filter. An account with no active link gets empty lists, not 403. Any visit outside the active links, voided, or not patient-visible answers 404. So does the id of a correction that is shown under another visit. |
| POR-10 | The portal is read-only. Its only writes are audit rows (PR 2). |
| POR-11 | Every portal read of clinical data writes an `access_log` row: `actor_type = PATIENT`, the account id, the patient and person, and the visit's facility (AUD-R6). Actions: `PORTAL_VIEW_HISTORY` (one row per linked clinic file, even when it has no visits) and `PORTAL_VIEW_VISIT` (one row, at the visit's clinic). A clinic's administrator sees only their own clinic's rows, marked as the patient's. |
| POR-12 | Visits from a clinic that was later suspended stay visible in the portal. It's the patient's own history. This closes Unknown #12. |

## Data (new migrations; none edited)

PR 1, `V12__patient_portal.sql`:

- `patient_account`:
  - `id`, `person_id` (NOT NULL, unique, FK person)
  - `email` (nullable until setup, lower-case CHECK, unique where not null)
  - `password_hash` (nullable until setup)
  - `status` (`PENDING_SETUP` | `ACTIVE`)
  - `created_at`, `activated_at`
  - A CHECK ties ACTIVE to email, password and `activated_at` being present.
- `patient_account_link`:
  - `id`, `patient_account_id`, `patient_id`, `facility_id`
  - `linked_by_staff_role_id`, `linked_at`
  - `unlinked_at`, `unlinked_by_staff_role_id`, `unlink_reason`
  - A unique index on `patient_id` where `unlinked_at` is null.
  - An index on `patient_account_id`.
- `patient_account_setup_token`:
  - `id`, `patient_account_id`, `patient_id`, `facility_id`, `created_by_staff_role_id`
  - `token_hash` (unique), `expires_at`, `used_at`, `superseded_at`, `created_at`
  - Open-token uniqueness per account, as `ux_invite_token_open`.
- `patient_refresh_token`: shaped like `platform_refresh_token`, keyed by
  `patient_account_id`.
- Conditional `carepath_app` grants on every new table and sequence, with no DELETE.

PR 2, `V13__portal_visits.sql`:

- `access_log.patient_account_id` (nullable), and a CHECK that PATIENT rows carry it and STAFF
  rows don't.
- Cancels every open setup link, and ends every active link given the old way and every portal
  session (see "The doctor hands over the link").
- No new table, so no new grants.

## Endpoints

PR 1:

- `GET /api/v1/patients/{id}/portal-access`:
  - Who: any staff who can open the patient file.
  - Returns: the verification status (verified, at, clinic name), this clinic's
    state (`NONE`, `SETUP_LINK_GIVEN`, `LINKED`), and its open link's expiry if any.
  - Another clinic's patient answers 404.
- `POST /api/v1/patients/{id}/portal-access` with body `{national_id}`:
  - Who: RECEPTIONIST, ADMIN.
  - Returns `{setup_link, expires_at}` with no-store.
  - Audited `LINK_PATIENT_ACCOUNT`.
- `POST /api/v1/patients/{id}/portal-access/unlink` with body `{reason}` (1–500):
  - Who: ADMIN.
  - Audited `UNLINK_PATIENT_ACCOUNT`.
  - With no active link and no open setup link here: 404.
- `POST /api/v1/portal/auth/setup` with body `{token, email, password}`:
  - Public, rate-limited per IP, with Turnstile.
  - Returns the access token plus the refresh cookie.
- `POST /api/v1/portal/auth/link` with body `{token, email, password}`:
  - Public, rate-limited per IP and per email, with Turnstile.
  - Adds the link's clinic and returns a session, like setup.
- `POST /api/v1/portal/auth/login`, `/refresh`, `/logout`: as the platform realm.
- `GET /api/v1/portal/me`: the name (newest linked file), email, the verification line, and the
  linked clinics (id, name).

PR 2:

- `POST /api/v1/patients/{id}/portal-access` is removed. Two endpoints replace it:
  - `POST /api/v1/patients/{id}/portal-access/card-check` with body `{national_id}`:
    RECEPTIONIST, ADMIN. Returns the portal-access state, never a link.
  - `POST /api/v1/patients/{id}/portal-access/setup-link`, no body: DOCTOR. Returns
    `{setup_link, expires_at}` with no-store. Audited `LINK_PATIENT_ACCOUNT`.
- The portal-access state gains `card_checked_until`: when this clinic's good check stops
  counting, left out when there is none.
- `GET /api/v1/portal/visits`: nested like the staff history. No cap, because the staff history
  has none (an earlier version of this line said it did). It leaves out the notes and says
  whether there are any (`has_notes`).
- `GET /api/v1/portal/visits/{id}`: one visit with its notes and corrections.
- Both reads share one allowance of 30 a minute per portal account (`PORTAL_VISITS_RATE_LIMITED`),
  because each adds access-log rows that can't be deleted. That slows a script down; it doesn't stop
  one from filling the newest page of the log, so the log's screen needs a staff or patient filter
  when it is built. With Redis down they are let through:
  it is the patient's own history.
  The patient's access log (A9) spends from the same allowance, though reading it writes no row.
- The administrator's access log gains `actor_type`, so a patient's own reads don't look like
  staff rows with no name.

Each endpoint goes in `AuthorizationCoverageTest`, and `docs/api/contract.txt` is
regenerated with each PR. New `DomainError` codes are added to the contract with it.

## Calls I made (open to change)

- Who checks the card: RECEPTIONIST and ADMIN. The old checklist also allowed NURSE. Who gives
  the link was my call in PR 1 and is now the owner's: a doctor.
- Unlinking gets a small screen (ADMIN). The checklist had none, but without it a
  mistaken link can't be undone.
- **Session length.** The idle window is 14 days and the cap is 30 days, both
  configurable. Patients sign in rarely, so a short window would sign them out every
  time.
- The patient's name comes from the newest linked clinic's file (changed after the review).
- **Visit rows.** A row shows the diagnosis; the notes are on the detail page only.
- `SUSPENDED` and self-registration are left out (above).

## Left to the builder

- **Revalidating sessions.** How a patient session is revalidated on each request,
  following the platform realm's pattern.
- **Name lookups.** How names are looked up (clinic name, doctor name) without N+1
  queries.
- **Front-end session state.** The portal session in the front end: its own state next
  to the staff session, with 401 handling through `http.ts` and the portal refresh path.
