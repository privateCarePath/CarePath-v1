# Sharing a Record by QR (B6, D32) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** With the patient's consent on their own phone, one doctor reads the patient's visits and allergies from their other clinics for 24 hours, and the patient sees who can read and stops it.

**Architecture:** A new module `share`. The consent is four small tables; nothing is copied. Every query that reads another clinic's rows starts from one piece of SQL, "this share is open now, for this doctor and this file". The endpoints exist only when `RECORD_SHARING` isn't `off`.

**Tech Stack:** Java 21, Spring Boot 4.2, PostgreSQL 16; React 18 + TypeScript + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-30-record-sharing-design.md`

## Global Constraints

- Rules SHR-1 to SHR-18 bind every task. `V24` only adds; the version of the app before it must run on the new database.
- The owner's answers: the QR is on the doctor's screen, a share lasts 24 hours, every clinic starts ticked, openings show on "Who can see my record".
- A code works for 5 minutes. The share ends 24 hours after the doctor asked, so the time in the consent text is the time that counts.
- New codes: `RECORD_SHARE_NOT_FOUND` 404, `RECORD_SHARE_REQUEST_INVALID` 400, `RECORD_SHARE_CLINICS_CHANGED` 409, `RECORD_SHARE_TEXT_CHANGED` 409. One new `AuditAction`, `VIEW_SHARED_RECORD`.
- Locks in one order: the account, then the request. A doctor's own requests take a lock of their own first.
- Limits are spent before a transaction starts. Stop has none.
- Stop and tell the owner if the tenant filter would have to open, a staff query wouldn't start at an open share, clinic A's data would be copied, the migration isn't additive, or a test would have to be skipped. Older tests get added lines only.

## Review Focus

1. A doctor watches the state while the patient refuses, or the wrong person scans: the answer stays byte for byte the same until the 5 minutes end. (Task 3)
2. The patient stops the share while the doctor's read is under way: that read still shows in the patient's openings, and the next one is 404. (Tasks 4 and 5)
3. A clinic is unlinked and linked again, a doctor is invited again, a licence is verified again: the old share stays shut. (Task 4)
4. A visit is withdrawn, hidden, or was corrected and then withdrawn: neither its text nor a count of it reaches the doctor, and what still stands does. (Task 4)
5. The app goes back to `off` with shares open: nothing reads them, and the portal answers as it did before this feature. (Task 2)

---

## Pull request 1: the server

### Task 1: The tables

**Files:** `V24__record_shares.sql`. Test: `migration/V24RecordSharesIT`.

**Produces:** `record_share_request`, `record_share`, `record_share_clinic`, `record_share_end`, as in the spec. `record_share.agreed_at` and `record_share_end.ended_at` are the database's `now()`.

- [x] Failing tests: the three consent tables take no `UPDATE` or `DELETE`, as owner and as `carepath_app`; one share for a request; one end for a share; one open request for a doctor and a file; a file, doctor, or link of another clinic is refused by the keys; it runs on a database with data.
- [x] The migration. Green. Commit.

### Task 2: The setting and the consent text

**Files:** `share/RecordSharing.java`, `share/OnlyWhenSharing.java`, `share/ConsentText.java`, `share/ShareLanguage.java`; `src/main/resources/consent/record-share/draft-1.ar.txt`, `draft-1.en.txt`; `application.yml`; `PortalProfileResponse.record_sharing`; `deploy/server/docker-compose.yml`, `.env.example`, `README.md`; `deploy/check/docker-compose.check.yml`. Tests: `share/RecordSharingTest`, `share/ConsentTextTest`, `web/RecordSharingOffIT`.

**Produces:**
- `enum RecordSharing { OFF, TRIAL, ON }`, `static RecordSharing of(Environment)`; a bean of it. Blank is `OFF`; an unknown value, or `ON` with a draft text, throws `IllegalStateException` naming `RECORD_SHARING`.
- `@OnlyWhenSharing`: a condition on the controllers, so that with `OFF` their addresses don't exist.
- `ConsentText.VERSION = "draft-1"`, `isDraft()`, `text(ShareLanguage, String doctor, String clinic, OffsetDateTime until)`. A version's files are never edited once somebody agreed to them.

- [x] Failing tests: the values at startup; both texts with names and time; with `off`, each address answers exactly like one that doesn't exist, also to the wrong role and with a bad body, an older share included, and `GET /portal/me` has no `record_sharing`.
- [x] Implement. Green. Commit.

### Task 3: Asking, and what the doctor's screen may know

**Files:** `share/RecordShareRequest.java`, `RecordShareRequestService.java`; `repository/RecordShareRequestRepository.java`, `RecordShareRepository.java`; `web/RecordShareController.java`; DTOs `RecordShareRequestResponse(shareLink, expiresAt)`, `RecordShareStateResponse(state, until, trial)`; `DomainError`; `CarePathSecurityProperties`. Tests: `web/RecordShareRequestIT`, `share/RecordShareLimitsTest`.

**Produces:** `POST /patients/{patientId}/record-share/requests`, `GET /patients/{patientId}/record-share`; `OpenShare.FOR_DOCTOR`, the SQL every doctor's query starts with (parameters `:fileId`, `:clinicId`, `:doctorId`).

- [x] Failing tests: who may ask, and from which files; only the hash is stored; a new request ends the older one; two at once leave one open; another clinic's patient is 404; the state answers of Review Focus 1.
- [x] Implement. Green. Commit.

### Task 4: Agreeing, reading, and every way it ends

**Files:** `share/RecordShare.java`, `RecordShareConsentService.java`, `SharedRecordService.java`; `repository/SharedRecordRepository.java`; `web/PortalShareController.java`; DTOs; `AuditAction`, `PatientActivity`. Tests: `web/RecordShareConsentIT`, `web/SharedRecordIT`, `web/RecordShareEndsIT`, `architecture/OpenShareTest`, and one line in `PatientActivityTest`.

**Produces:** `POST /portal/record-shares/open|agree|refuse`, `POST /portal/record-shares/{id}/stop`, `GET /patients/{patientId}/record-share/record`.

- [x] Failing tests: everything in the prompt's list for Step 1 and in the spec's "Tests", and Review Focus 2 to 4. The parity test compares a share of every clinic with `PortalVisitService.history`.
- [x] Implement. Green. Commit.

### Task 5: Who can see my record

**Files:** `RecordShareConsentService.list`, `repository/RecordShareRepository`, DTO `PortalRecordShareResponse`; the words for `VIEW_SHARED_RECORD` and the new codes in the frontend (`AccessLogPage.tsx`, `PortalAccessLog.tsx`, `messages.ts`). Tests: `web/PortalRecordSharesIT`, the frontend's word tests.

- [x] Failing tests: open ones first; why each ended; openings, newest 20 and how many in all, also from a clinic that isn't linked; clinic A's administrator sees nothing; someone else's shares never show.
- [x] Implement. Green. Commit.

### Task 6: The rules around it

- [x] `AuthorizationCoverageTest`, `EndpointRules` and `ClinicWorld`, `LogPrivacyIT`, `deploy/check/journey.py`, the contract. Both full suites. Commit, push, draft pull request.
- [x] The fresh review; its findings dealt with. **Stop: the owner looks at the results.**

## Pull request 2: the screens (after the owner's yes, 1 January 2027)

The owner also decided: the consent text names the patient's own reports and the clinics' answers (`draft-2`), and the
reason of a correction stays visible, as in the PDF.

**Review Focus (pull request 2).** What no single task's test is sure to catch:

1. A laptop whose clock is wrong: the countdown starts from the answer, and only the server says that the time is over.
2. The connection drops between the patient's yes and the doctor's screen: neither side may say that nothing happened.
3. A record that stays in the page after it was closed (hidden by style only, in an address, in storage, in a title).
4. Someone else signed in on the phone: nothing names the doctor or the clinic, and there is a way to change account.
5. A page left open while the share was replaced by one with fewer clinics.

### Task 7: The consent text, the doctor's panel, the QR and the shared record

**Files:** `consent/record-share/draft-2.{ar,en}.txt`, `ConsentText.java`; `frontend/src/api/recordShare.ts`,
`i18n/Words.tsx`, `screens/patients/{RecordSharePanel,AskRecordDialog,SharedRecordPage,SharedClinics}.tsx`,
`recordShare.test.tsx`, `sharedRecord.test.tsx`; `PatientFile.tsx`, `App.tsx`, `messages.ts`, `admin.css`.

**Produces:** `recordShareApi.{ask,status,record}`; the route `/staff/patients/:id/other-clinics`, doctors only.

- [x] `draft-2`: the text names the notes, the reports and the answers. The files of `draft-1` stay.
- [x] The panel, only for a doctor with a verified licence, on a file with a national ID that isn't linked to another:
      nothing when the address is a 404; the button; "Open their record … until"; the trial banner.
- [x] The QR: the countdown, a question every 3 seconds while the page is visible, the record opens by itself. Tests:
      the time ran out, no answer from the server, the page hidden, cancelled, too many codes.
- [x] The record: by clinic, the fixed sentence, until when, the three answers about allergies, corrections, reports and
      answers, never a number for what is missing. Tests: stopped while it is open, 60 seconds without an answer, 5
      minutes without a touch, replaced by a newer one, not loaded, already over. What is closed isn't in the page.
- [x] Printing gives one line.

### Task 8: The consent page and "Who can see my record"

**Files:** `api/portalShares.ts`, `api/portal.ts` (`recordSharing`); `screens/portal/{PortalSignIn,PortalShare,PortalSharing}.tsx`,
`share.test.tsx`, `sharing.test.tsx`; `PortalLogin.tsx`, `PortalLayout.tsx`, `PortalAccessLog.tsx`, `App.tsx`, `messages.ts`, `auth.css`.

**Produces:** the routes `/portal/share` (outside the portal's frame) and `/portal/sharing`.

- [x] The code's page: the token leaves the address bar and is kept in memory; signing in on the same page; who asks, the
      clinics with their ticks, what is seen, until when, the warning, the consent text marked "temporary, waiting for the
      lawyer's wording".
- [x] Tests: the time ended while the patient was reading, the patient refused, the connection dropped after agreeing,
      nothing to share, not this account, the text changed, a clinic went, every clinic unticked, two presses.
- [x] The list with Stop, why each ended, when each was opened; its entry in the top bar only when sharing is on; a line on
      "Who opened my record" that leads to it.
- [x] Both languages and directions, phone first.

### Task 9: Seen working

- [x] `journey.py`: the whole scenario with two clinics.
- [x] `deploy/demo`: two clinics and one patient with made-up data, laptop and phone on one network, tried first.
- [ ] Screenshots. README, roadmap and spec brought up to date.
- [ ] The fresh review; its findings dealt with. **Stop: the owner looks at the results.**
