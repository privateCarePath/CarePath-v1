# Review and dispute (A6): design

Approved by the owner on 2026-12-23 ("Doctors and admins").

## Why

A patient can now read their visits in the portal (A7). If one is wrong or never happened, all
they can do is call the clinic. This piece lets them say "this is right" or "something's wrong",
and makes the clinic's answer part of the record. It catches wrong and false entries without
letting anyone quietly change what was written.

## Goals

- A patient confirms a visit, or reports it with a reason.
- A doctor sees the report on the visit and corrects the visit or replies. An administrator sees
  every report, so a doctor can't ignore one about themselves.
- The patient reads the clinic's answer, also when the clinic withdraws the visit.
- An administrator withdraws a reported visit from the report (Unknown #11, the void screen).

## Non-goals

- Email or any other notice (D15). The clinic learns of a report when someone opens CarePath.
- A "closed" state. An answer doesn't end a report; "answered" only means that an answer exists.
- A screen to void a visit nobody reported. An administrator can't read visits, so there is
  nothing to start from. The API route from A5 stays.
- Capacity checks (REV-R2, REV-R3). v1 registers nobody under 21 (D3), as visits already assume.
- Nurses and reception. They can't read visits, so they can't judge a report. (The old system let
  them answer through the API and gave them no screen.)

## Anti-goals

- Anything a patient or an answer does that changes or deletes a `visit` row, a review or an answer.
- A review of words the patient hasn't read.
- A diagnosis or notes in anything an administrator sees.
- A reported visit that vanishes from the patient's list with no word from the clinic.

## Approaches considered

1. **Port the old module as it is.** Least thought, but it keeps its gaps: the patient never reads
   the answer, a voided visit vanishes, both versions of a corrected visit wait for a review, and
   "withdraw" is two calls from the browser that can stop halfway.
2. **Its tables, with one rule for versions and one for answers (chosen).** A review belongs to
   the exact version the patient read. Every answer (a reply, a correction, a withdrawal) is one
   row of the same kind, so "answered" has one meaning everywhere.
3. **A ticket with states and an owner.** Useful for a large hospital. Too much for a clinic of a
   few people, and it needs notices to be worth anything.

The owner chose who answers: doctors and administrators.

## Rules

- **REV-1 Versions.** A visit and its corrections are versions of one visit. Only the newest
  version that isn't voided can be reviewed, once (`VISIT_ALREADY_REVIEWED`), and for good. A later
  correction is a new version, so it can be reviewed again. This is the rule the old system missed
  (STOP ب, REV-R9). One exception: when a version in the middle is voided on its own, the patient's
  list shows what is left as separate visits, and each can be reviewed. The screens can't do that
  today, only the API can.
- **REV-2 What was read.** The request names the version. If the doctor corrected the visit in the
  meantime, the answer is 409 `VISIT_CHANGED`, nothing is written, and the page shows the new version.
- **REV-3 Whose.** Only a visit the patient can see now: an active link, visible to the patient,
  not voided. Anything else is the same 404 `VISIT_NOT_FOUND`, reviewed or not.
- **REV-4 Reasons.** `I_DID_NOT_ATTEND`, `ATTENDED_BUT_CONTENT_WRONG`, `NOT_THIS_DOCTOR`, `OTHER`.
  A few words are optional, and required with `OTHER` (`DISPUTE_DETAIL_REQUIRED`). At most 1,000
  characters, like every other reason in the record.
- **REV-5 Answers.** Each is one row: `REPLY`, `CORRECTION` or `WITHDRAWAL`, at most 1,000
  characters.
  - A reply comes from a doctor with an active grant, or an administrator. There can be several.
  - Correcting a visit answers every unanswered report on its versions, with the correction's
    reason. The patient can already read that reason.
  - Voiding a reported version answers its report with the void's reason, also if it was answered before.
  - A `CORRECTION` answer names its correction. Once that correction is voided, the answer no longer
    counts: the report is unanswered again, and the next correction answers it.
- **REV-6 Not about yourself.** Staff can't answer, or withdraw, on a report they made as a
  patient: 409 `OWN_REPORT`. An administrator who is also the visit's doctor can answer and withdraw
  (the owner's decision, 2026-12-23): a clinic with one doctor may have nobody else.
- **REV-7 Withdrawing.** From a report, an administrator voids every version of the visit that
  still stands, in one transaction. Voiding only the reported correction would bring the original
  back as if it were right. The A5 route still voids one version and lists the rest (D18).
- **REV-8 What the clinic sees.** The doctor's history marks a version the patient confirmed or
  reported. A version that is voided and reported stays in that history, marked as both (VIS-R11);
  a voided version nobody reported stays out.
- **REV-9 What the patient sees.** The review and the answers show under the version they belong to.
  An answer is from "the clinic", without a staff name. A version that was reported and then voided
  leaves one line: when, where, "The clinic withdrew this visit", the report and the answer. While
  another version of that visit still stands, it says "The clinic withdrew this version of the visit"
  instead (`version_only` in the API). No diagnosis, notes or correction reason. A `CORRECTION` answer
  carries that reason, so it's left out there; replies and the withdrawal stay. For the same reason, the
  answer of a correction that was voided is left out under a version that still stands. The doctor's
  history keeps the whole record.
- **REV-10 Append-only.** Both tables refuse UPDATE and DELETE by trigger and by grant.
- **REV-11 Audit, in the action's transaction.** One row each: `PATIENT_REVIEW_CONFIRMED` and
  `PATIENT_REVIEW_DISPUTED` (the patient), `CLINIC_ANSWERED_DISPUTE` (a reply). A correction and a
  void keep their own rows. Reading the administrator's list writes one `DISPUTE_LIST_VIEWED` row per
  patient shown.
- A review also spends one of the patient's 30 reads a minute.

## What people see

### Patient

- **The visit's page:** under the newest version, **This is right** and **Something's wrong**. Both
  ask first and say that it can't be changed later. "Something's wrong" asks for one of: "I wasn't at
  the clinic that day", "I was there, but what's written is wrong", "I saw a different doctor",
  "Something else". Below, "What should the clinic know?".
- **The list:** a tag on each visit: "Waiting for your check", "You confirmed this", "You reported a
  problem". A report shows its answers under it.
- After a correction: the old report and its answer stay under the old version, and the new version
  waits for a check.

### Doctor (patient file)

- Tags "Patient confirmed", "Patient reported a problem" and "Voided". A report shows the reason, the
  patient's words, and the answers with their author and date.
- **Reply** on a report. The dialog says that the patient reads it and it can't be changed.
- **Correct** works on the newest version that isn't voided. There is no button when all are voided.

### Administrator (PR 2)

- A **Reports** tab with the number of unanswered reports. The page lists them newest first,
  unanswered or all, 25 at a time.
- Each shows the file number, visit date, doctor, reason, the patient's own words, the answers, and
  whether it was withdrawn. Never the diagnosis or notes.
- **Reply** and **Withdraw the visit**. Withdrawing says that the visit leaves the patient's file,
  that it can't be undone, and that the patient reads the reason.

## API

| Method | Path | Who | PR |
|---|---|---|---|
| POST | `/api/v1/portal/visits/{id}/confirm` | PATIENT | 1 |
| POST | `/api/v1/portal/visits/{id}/dispute` | PATIENT | 1 |
| POST | `/api/v1/visits/{id}/dispute/responses` | DOCTOR, ADMIN | 1 |
| GET | `/api/v1/clinic/disputes` | ADMIN | 2 |
| GET | `/api/v1/clinic/disputes/count` | ADMIN | 2 |
| POST | `/api/v1/visits/{id}/dispute/withdraw` | ADMIN | 2 |

`{id}` is always a version's own id. Not ported: `GET /portal/reviews/pending` (it had no screen;
the list carries each version's review) and `GET /visits/{id}/dispute` (the history and the
administrator's list carry the answers).

## Tables (`V14`)

`visit_review`: clinic, visit (unique), state, reason, words, portal account, time.
`visit_review_response`: clinic, review, staff member, acted as (`ADMIN` or `DOCTOR`), kind, words,
the correction it came from (`CORRECTION` only), time. The checks from the old schema stay: a confirmation has no reason or words, a report has a
reason, `OTHER` has words. `person_id` isn't ported: the account names the person.

## Pull requests

1. **The patient's side, and the doctor's view and reply.** Both tables, the portal, the patient file.
2. **The administrator's page.** The list, the count, withdrawing.

## Calls made while writing this

- A correction or a void answers the report by itself, so an administrator isn't asked to reply to
  something a doctor already fixed.
- Withdrawing voids all versions, not only the reported one.
- A reported visit isn't shortened to one line in the patient's list, as it was in the old system: the
  patient needs to see what they reported.
- A doctor can correct a visit in the same second an administrator withdraws it. The correction then
  stands, the patient sees it, and can report it. Not locked against.

## Calls made for PR 2

- **A correction still counts as an answer.** A small correction therefore takes a report out of
  Unanswered. It stays under All with the correction's reason, tagged "Correction", and the patient can
  report the new version.
- **Withdrawing starts from a version that still stands.** If the reported version was voided through
  the API while a correction of it stands, the page offers Reply only. From the
  screens, only a correction made in the same second as a withdrawal can leave that state.
- **File number, no name.** The name isn't needed to judge a report.
- **The number is read on each page change**, not live. Notices are deferred (D15).
