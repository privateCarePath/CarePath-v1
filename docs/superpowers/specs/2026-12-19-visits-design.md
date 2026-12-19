# Visits: design

**Date:** 2026-12-19
**Roadmap phase:** A5 (visits), `PORT-CHECKLIST.md` §7.
**Status:** approved in conversation, 2026-12-19.

## Why

A doctor who opens a patient's file finds an empty "Visits" area. Recording a visit is the
first half of the loop the first version exists for: a doctor records a visit, the patient
sees it and confirms or disputes it. Review and dispute (A6), the portal (A7) and the PDF
(A8) all read the visits this piece writes.

## Goals

- A doctor records a visit from the patient's file: date and time (default now), diagnosis,
  notes, and "hide from the patient" (`patient_visible`, set once, default visible).
- The file lists the patient's visits, newest first.
- A doctor corrects a visit: a new row with the correction and a required reason. The
  original stays byte-identical, and the correction shows under it, marked as one.
- An admin can void a visit with a required reason (API only in this piece).
- Screens in Arabic first and English second, right to left and left to right, phone-friendly.

## Non-goals (later pieces)

- Unidentified emergency patients (Unknown #16): their own piece, right after this one.
- The void screen: it comes with the dispute piece (A6), which gives the admin an entry point.
  Same precedent as the admin's access-log view in A3/A4.
- The "visit waiting for your review" notice (VIS-R12): there is no portal yet. A6/A7.
- The idempotency layer (Unknown #17): not ported. The screen disables "Save" after one
  press instead.
- The doctor-credential gate (A10), allergies (Unknown #2), companions (dropped by D3).

## Anti-goals

- Any way to change or delete a visit row: no PUT, PATCH or DELETE route, and the database
  refuses UPDATE and DELETE on `visit` and `voided_visit` by trigger and by grant.
- A visit read with no access-log row, or a row for a read that didn't happen.
- Another clinic's patient or visit answering anything but 404.
- A doctor recording or correcting a visit about their own person.

## Decisions already taken

- **D3:** a visit for a patient who isn't of full capacity is refused with
  `422 MINOR_NOT_SUPPORTED_IN_BETA`. No `visit.companion_*` columns.
- **D5:** reads are tenant-scoped and fail closed. **D6:** this piece adds its own Flyway
  migration with the conditional `carepath_app` grants (SELECT, INSERT only, no UPDATE or
  DELETE).
- CLAUDE.md: request DTOs with `@Valid` and size limits, every route in
  `AuthorizationCoverageTest`, the contract file regenerated.

## Approaches

1. **Port the legacy visit module class for class** (`Visit`, `VoidedVisit`, `VisitService`,
   `VisitController`, the trigger from legacy V3), dropping the companion, capacity, dispute,
   notification and idempotency parts, and port its tests (`VisitAppendOnlyIT`,
   `VisitServiceTest`). **Picked:** D2 says legacy code ports class for class, and the
   tests already cover the rules.
2. Rewrite visits fresh against the design canvas's Visits page. Rejected: that is Track B
   (B8, appointments and the visit queue), and it would throw away proven append-only tests.
3. Port the backend only and leave the screens for the frontend port (A9). Rejected: every
   v1 piece so far ships its screen, and the empty Visits area is the point of this one.

## The design

**Endpoints** (paths as legacy):

| Method | Path | Who | Notes |
|---|---|---|---|
| POST | `/api/v1/patients/{patientId}/visits` | DOCTOR | 201. Doctor from the token, department from the doctor, specialty snapshotted. |
| GET | `/api/v1/patients/{patientId}/visits` | DOCTOR | Newest first, corrections nested under their original (oldest first), voided visits left out. Writes an access-log row. |
| POST | `/api/v1/visits/{id}/amend` | DOCTOR | 201. New row with `amends_visit_id`, `amendment_reason`; inherits `visit_datetime`. |
| POST | `/api/v1/visits/{id}/void` | ADMIN | 200. One row in `voided_visit`; a second void is 409. |

**Request limits (agreed):** diagnosis up to 2,000 characters, notes up to 10,000.

**Builder's calls, new in v1 (legacy has none of these; flagged for the owner):**
amendment reason and void reason up to 1,000 characters (legacy: required, non-blank, no
cap); a visit needs a diagnosis or notes (legacy accepts an empty visit); `visit_datetime`
may not be more than five minutes in the future (legacy accepts any date).

**Rules ported:** VIS-R1 to VIS-R7, VIS-R9, VIS-R10. VIS-R8 on the clinician side only
(portal side is A6). VIS-R11 (voided-but-disputed stays visible) waits for disputes in A6.
VIS-R13 becomes the D3 refusal. VIS-R5 gets the missing amend test. VIS-R6 gets a test.

**Schema (new migration):** `visit` and `voided_visit` as in checklist §7.4 minus the
companion columns, plus what the checklist flagged as missing: a CHECK that an amendment
has a reason, and an index on `amends_visit_id`.

**Screens:** in the patient file, the Visits area lists visits (date, doctor, specialty,
diagnosis, notes, "hidden from patient" tag) with each correction under its original. A
doctor sees "Record visit" (a dialog) and, on each visit, "Correct" (a dialog asking for the
fix and the reason). Non-doctors see no Visits area content they can't read.

## Left to the builder

- Error codes for self-visit, already-voided and validation failures, following `DomainError`.
- The access-log action names for record, view history, amend and void.
- How non-doctor staff see the Visits area (hidden, or a short note that only doctors can
  read visits).
