# Patients and the access log — design

**Date:** 2026-12-17
**Roadmap phases:** A3 (audit / access_log) and A4 (identity: patients), built together.
**Status:** approved in conversation ("go"), 2026-12-17.

## Why

The admin screens let a clinic join CarePath and build its team, but staff who sign
in find an empty page. This is the first piece that gives a clinic a daily reason to
open CarePath: the receptionist registers patients and anyone on the clinical team
finds them again. Visits, the patient's review, the portal and the PDF build on it,
in that order (A5 → A8).

The access log comes in the same piece because it has no screen of its own and must
exist before the first patient row: every time staff see a patient, a row is written
that nobody can edit or delete.

## Goals

- Register a patient by Egyptian national ID, or by passport for someone without one.
- Find a patient again: by national ID, by file number, or by name plus one more detail.
- Open the patient's file (details only in this piece) and edit the details that may change.
- Log every registration, edit, profile view and search result shown, in an append-only table.
- Screens that look like the design canvas's **Patient Record** page and the
  **doctor portal** rows of `HANDOFF-BASIC.md`, in Arabic first, English second, phone-friendly.

## Non-goals (later pieces)

- Visits, prescriptions, history, attachments, allergies and chronic conditions
  (A5 and the clinical-facts decision, roadmap Unknown #2). The file shows an empty
  "Visits" area that says visits come next; there is no allergy strip yet.
- Unidentified emergency patients (Unknown #16): they wait for the visits piece,
  where clinical staff need them.
- The patient portal and the patient's own access log (A7).
- Sharing a file across clinics with the patient's SMS code (B6, needs SMS).
- A screen for the admin's access-log view. The API ships (A3 scope); a clinic admin
  has no patient access (SEC-R5), so the screen waits until it has an entry point.
  (Built in A9, by file number, at `GET /clinic/access-log` in place of
  `/patients/{id}/access-log`: [`2026-12-24-admin-access-log-design.md`](2026-12-24-admin-access-log-design.md).)
- Patient photos (needs file storage, B5).

## Anti-goals

- A national ID stored or shown anywhere: no column, log, URL, response or `toString()`
  holds the number (D17). Only the person's HMAC fingerprint is kept.
- A lookup that tells a receptionist a person is a patient at *another* clinic.
- A way to read a patient without leaving a row in the access log, the lookup cache included.
- An audit row for an action that did not happen, or an action that happened with no row.

## Decisions already taken (roadmap)

- **D3:** a patient under 21 is refused with `422 MINOR_NOT_SUPPORTED_IN_BETA`.
- **D9 / D17:** the person is the spine (same national ID = same person across clinics);
  only `person.national_id_hash` (HMAC-SHA256 with `NATIONAL_ID_PEPPER`) is stored.
- **D5:** reads are tenant-scoped and fail closed.
- Cross-cutting: paths under `/api/v1`, `@PreAuthorize` on every route, errors as codes.

## Approaches

1. **Port the legacy patient module as it is** (lookup cache, fuzzy duplicates, Arabic
   name normaliser, the aspect-based audit), dropping what D17 removed. Most proven;
   the legacy screens are not the design.
2. **Build the design's proposed Track B contract** (`/facilities/{id}/patients`,
   `file_no`, name + mobile + national ID all required). Closest to the canvas, but
   it is a *proposed* contract the roadmap schedules after the port, and it throws
   away tested legacy rules.
3. **Port the legacy rules behind today's paths, and take the design's shape for the
   screens and the file number** (chosen). Keeps the tested behaviour (person spine,
   duplicate checks, Arabic matching, append-only log) and gives the clinic what the
   canvas shows: a file number, mobile on every patient, search with a separate mobile
   field, and "your opening of this file is logged under your name".

## Who can do what

| Action | DOCTOR | NURSE | RECEPTIONIST | ADMIN only |
|---|---|---|---|---|
| Register, find, open, edit a patient | yes | yes | yes | no (SEC-R5) |
| Read a patient's access log (API only) | no | no | no | yes |

A person who is both ADMIN and DOCTOR (the owner-doctor) gets patient access through
DOCTOR. The staff home grows a **Patients** tab for clinical staff and keeps **Staff**
for admins; someone with both sees both.

## Registering a patient

The form asks for:

- **Full name** (required, stored exactly as typed).
- **Mobile** (required, Egyptian mobile `01[0125]` + 8 digits; Arabic digits accepted).
  Taken from the user's own decision #11 in `HANDOFF-BASIC.md`.
- **ID type:** National ID (default) or Passport.
  - **National ID:** 14 digits (Arabic digits accepted), decoded before any database
    work (ID-R1, check digit behind the existing switch, ID-R2). Birth date, sex and
    birth governorate come from the number only (ID-R3). Under 21 → `422
    MINOR_NOT_SUPPORTED_IN_BETA`.
  - **Passport:** passport number (stored on the patient, the only identifier such a
    patient has) and a required tick, "The patient is 21 or older" — there is no
    birth date to check (my call: the Beta blocks minors and a passport carries no
    date the system can trust). No birth date or sex is stored.
- Optional: address, governorate.

Duplicate rules, in order:

1. **Same person already a patient here** (same national-ID fingerprint, or same
   passport number at this clinic) → `409 PATIENT_EXISTS` with
   `{id, full_name, file_no}`; the screen offers **Open their file** (ID-R9, ID-R10).
2. **Possible duplicate** — same normalised name and same mobile, or same normalised
   name and same birth date (ID-R11) → `409 POSSIBLE_DUPLICATE` with a short list
   (name, file number, mobile last 4, age). The receptionist opens one of them, or
   ticks "This is a different person" and sends again with
   `acknowledge_duplicate_warning`. *Your decision #11 made same name + mobile a hard
   duplicate; I made it a warning because siblings often share a parent's mobile.*
3. Otherwise create. A national-ID patient re-uses the person if the fingerprint
   exists (ID-R7); a passport patient gets a new person.

The new patient gets the clinic's next **file number** (1, 2, 3 … per clinic, never
reused, unique per clinic). It replaces the legacy `mrn` column that nothing wrote.

## Finding a patient

One search box and a separate mobile box (the canvas's layout):

- **14 digits** in the box → national-ID lookup (`POST /patients/lookup`, number in
  the body). One result or one 404 that looks the same whether no such person exists
  or the person isn't a patient here (ID-R16). Rate limit 10 a minute per staff
  member. A short Redis cache maps (clinic, fingerprint) → patient id and fails open
  (ID-R17); a hit still re-reads the patient through the tenant filter and is logged.
- **Digits only, shorter** → file number, exact match.
- **Anything else** → name search. It needs a second detail: mobile, or birth date,
  or sex (ID-R15). Arabic names match after normalisation (ID-R12: hamza forms, ى/ي,
  ة/ه, diacritics, tatweel, Arabic digits, "عبد ال…" folding); the typed name is kept
  beside its normalised key (ID-R13). `%` and `_` in the name are escaped (the legacy
  gap). Results are always a list (never auto-open), capped with a `truncated` flag,
  and show name, file number, age, sex and **mobile last 4 only**.

Every result shown writes one access-log row per patient (AUD-R4).

## The patient's file

Header: name, sex, age, file number, mobile, the clinic's own note **"Only what was
recorded at your clinic shows here"**, and **"Your opening of this file is logged
under your name"** (both from `HANDOFF-BASIC.md`). A national-ID patient shows a
"National ID" tag, never the number.

Body, this piece: **Details** (mobile, address, governorate, occupation, marital
status, emergency contact name/phone/relation, blood type) with **Edit**, and an
empty **Visits** area. Name and the identity fields:

- The ID type, the national-ID person link and the passport number never change
  (ID-R19); sending a different value → `400 IMMUTABLE_FIELD`.
- Birth date and sex never come from input (ID-R3).
- The name can be corrected (legacy behaviour); the normalised key follows it.

Opening the file writes `VIEW_PROFILE`; saving writes `UPDATE_PATIENT`.

## The access log

Ported from the legacy `access_log` (§6), minus guardianship:

- Columns: facility, actor type (STAFF now, PATIENT for the portal later), user,
  staff role, the actor's staff types at the time (display only, AUD-R7), patient,
  person, action, time. No foreign keys, append-only: a trigger refuses UPDATE and
  DELETE (AUD-R5).
- Actions in this piece: `REGISTER_PATIENT`, `UPDATE_PATIENT`, `VIEW_PROFILE`,
  `SEARCH_RESULT_SHOWN`. The enum carries the later actions as the phases need them.
- **The row commits with the action, in the same transaction** (closes Unknown #19).
  If the action rolls back, so does its row; if the row can't be written, the action
  fails. Failed attempts leave no row (AUD-R2, as legacy). A test pins both
  directions before the mechanism is written.
- `GET /api/v1/patients/{id}/access-log` (ADMIN): newest first, keyset pages of
  1–100 (default 25, AUD-R8 cursor), tenant-checked (404 for another clinic's
  patient). Reading the log is not itself logged (AUD-R11, as legacy).

## API (all under `/api/v1`, snake_case, errors as codes)

| Method | Path | Notes |
|---|---|---|
| POST | `/patients` | register; 201 with the patient, 409/422 as above |
| POST | `/patients/lookup` | `{national_id}` in the body; rate-limited |
| GET | `/patients/search` | `q`, `phone`, `birth_date`, `gender`, `size`; or `file_no` |
| GET | `/patients/{id}` | profile |
| PATCH | `/patients/{id}` | details; unknown properties refused |
| GET | `/patients/{id}/access-log` | ADMIN; `cursor`, `size` |

The national ID never appears in a URL, a log line (`PhiMasker` already covers the
pattern) or a response.

## Data

One migration, `V7__patients_and_access_log.sql`, with its `carepath_app` grants (D6):
`pg_trgm`, `patient` (legacy columns minus insurance, photo and `mrn`; plus
`file_no`), a per-clinic file-number counter, `access_log` with its append-only
trigger and indexes. Insurance columns are not created (roadmap Unknown #14).

## Constraints

- Java 21 / Spring Boot 3.5, Flyway, Testcontainers ITs, the existing tenant filter
  and `TenantScopedRepository`.
- React 18 + TypeScript, the Broadsheet tokens and the admin shell components
  (`AppHeader`, `Tabs`, `DataTable`, `Dialog`, `StateViews`); CSP `'self'` only.
- Legacy tests named in §4.3 and §6.3 are ported with the code where the rule ships.

## What's left to the builder

- Class layout inside the modular monolith (a `patient` module beside `identity`).
- Whether the audit is an annotation plus aspect or an explicit writer call, as long
  as the same-transaction test passes.
- The cache TTL (legacy value unless there's a reason), cap sizes, and exact copy
  for the screens within the canvas's tone.

## Calls I made (check these)

1. Passport patients are allowed, with a required "21 or older" tick.
2. Same name + same mobile is a *warning*, not a hard duplicate.
3. Mobile is required for every patient (from your decision #11).
4. The admin's access-log screen waits; the API ships.
5. The audit row shares the action's transaction.
