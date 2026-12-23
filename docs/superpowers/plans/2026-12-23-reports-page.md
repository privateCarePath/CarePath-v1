# Reports page (A6, PR 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An administrator sees every patient report in one list, knows how many wait for an answer, and replies or withdraws the visit from there.

**Architecture:** One index (`V15`) and no new table. "Unanswered" is defined once, as a query fragment on `VisitReviewRepository` that the list, the count and the automatic answer of a correction all use. Withdrawing lives in `VisitService` next to `voidVisit` and shares its insert, so a visit is voided in one place. The page is a new screen in the clinic shell; the number in the menu lives in the staff session.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, Testcontainers, MockMvc; React + TypeScript + Vite + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-23-review-dispute-design.md` (this plan is its PR 2).

## Global Constraints

- An administrator never receives a diagnosis or notes, and the list names a patient by file number only.
- No national ID in any column, log, URL, response or `toString`. No patient's words, answer or reason in a `toString` or log either.
- Another clinic's report answers 404 `DISPUTE_NOT_FOUND`, never 403, and is in no list or count.
- The three new endpoints are ADMIN only: `@PreAuthorize("hasRole('ADMIN')")` on controller and service, and named in `AuthorizationCoverageTest`.
- Request bodies are records with `@Valid`; a reason is `@NotBlank`, at most 1,000 characters.
- Merged migrations are never edited. New one here: `V15__visit_report_index.sql`.
- Audit rows are written in the action's own transaction, so an audited read is never `readOnly`.
- Pages are 25 long, at most 100, by keyset cursor; a bad cursor or size is 400 `INVALID_PAGINATION`.
- Screen copy in both `ar` (Egyptian dialect) and `en`; typed text and names each in their own `<bdi>`; CSP `'self'` only.
- After a task that changes an endpoint: `mvn -q -B -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **Two administrators withdraw the same visit at once**, or one withdraws while the other's page is old: one wins, the other reads "already withdrawn" and sees the new state, and no version is left half voided. Tests in Tasks 2 and 4.
2. **Several versions of the visit were reported:** withdrawing from any one voids them all and answers each report, so none is left waiting. Test in Task 2.
3. **A new report arrives between page 1 and "Show more":** no report repeats and none is skipped. Test in Task 1.
4. **The correction that answered a report is voided:** the report is back under Unanswered and in the number. Test in Task 1.
5. **The administrator switches between Unanswered and All while a page is loading:** the late answer of the first tab never fills the second. Test in Task 3.

---

### Task 1: The list and the count (API)

**Files:**
- Create: `src/main/resources/db/migration/V15__visit_report_index.sql`, `src/main/java/com/carepath/web/ClinicReportController.java`, `web/dto/{DisputeReport,DisputePage,DisputeCount}.java`, `review/DisputeReportService.java`
- Move: `audit/AccessLogCursor.java` → `service/KeysetCursor.java` (same code and token format; its test moves too)
- Modify: `repository/VisitReviewRepository.java`, `review/DisputeAnswers.java`, `audit/{AuditAction,AccessLogReader}.java`, `docs/api/contract.txt` (generated)
- Test: `src/test/java/com/carepath/web/ClinicReportIT.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `DisputeAnswers.reviewsOf(List<Long>)`, `AccessLogWriter.recordStaffAccess(AuditAction, Collection<Long>)`.
- Produces:
  - `V15`: `CREATE INDEX ix_visit_review_disputed ON visit_review (facility_id, created_at DESC, id DESC) WHERE state = 'DISPUTED'`.
  - `GET /api/v1/clinic/disputes?unanswered=true|false&cursor=&size=` → `DisputePage(List<DisputeReport> items, String nextCursor)`, `nextCursor` left out on the last page. `unanswered` defaults to `true`. Newest report first.
  - `GET /api/v1/clinic/disputes/count` → `DisputeCount(long unanswered)`. No audit row: it names nobody.
  - `DisputeReport(long visitId, Long fileNo, OffsetDateTime visitDatetime, OffsetDateTime correctedAt, String doctorName, DisputeReason reason, String detail, OffsetDateTime reportedAt, boolean answered, OffsetDateTime withdrawnAt, List<DisputeAnswerView> answers)`. `visitId` is the reported version's id. `correctedAt` is set when that version is a correction; `withdrawnAt` when that version is voided. No patient id, no name.
  - `VisitReviewRepository.UNANSWERED`: the one JPQL condition on `r`. A report is unanswered when it has no answer other than a `CORRECTION` whose `correctionVisitId` is in `VoidedVisit`.
  - `VisitReviewRepository.findUnanswered(Collection<Long> visitIds)`, `countUnanswered()`, `findReports(boolean all, OffsetDateTime at, long id, Pageable)` (rows strictly after `(at, id)`; the first page passes the far future).
  - `AuditAction.DISPUTE_LIST_VIEWED`.

- [ ] **Step 1: Write the failing tests** in `ClinicReportIT`, with the set-up of `VisitDisputeIT`:
  - `theList_isNewestFirst_andShowsEachReport`: two reports; the item's field names are exactly the record's in snake_case; file number, doctor, reason, the patient's words and `answered: false` match.
  - `theList_carriesNoClinicalText`: diagnosis "Hypertension", notes "Salt"; the body contains neither, nor the patient's name.
  - `unanswered_leavesOutARepliedReport_andAllKeepsIt`; same for one answered by a correction. `answered` is true in All.
  - `aReportWhoseCorrectionWasVoided_isUnansweredAgain`: in the list, and the count goes 1 → 0 → 1.
  - `aWithdrawnReport_staysUnderAll_marked`: `withdrawn_at` set, absent from Unanswered.
  - `aReportedCorrection_carriesBothDates`.
  - `pages_neitherRepeatNorSkip_whenAReportArrivesBetween`: `size=2`, three reports, page 1, a fourth report, then the cursor gives exactly the oldest one and no `next_cursor`.
  - `aBadCursorOrSize_is400`: `cursor=zzz`, `size=0`, `size=101` → `INVALID_PAGINATION`.
  - `anotherClinicsReports_areNeitherListedNorCounted`.
  - `onlyAnAdmin_canRead`: doctor, nurse and receptionist get 403 on both, with no audit row.
  - `readingTheList_writesOneRowPerPatientShown`: two reports of one patient and one of another → 2 `DISPUTE_LIST_VIEWED` rows; an empty page and the count write none.
- [ ] **Step 2: Run** `-Dit.test=ClinicReportIT`. Expected: FAIL with 404 on `/api/v1/clinic/disputes`.
- [ ] **Step 3: Move the cursor.** Run `-Dit.test=PatientAccessLogIT` and the cursor's unit test. Expected: PASS.
- [ ] **Step 4: Write the migration, the queries and the service.** `DisputeReportService` has `page(boolean unanswered, String cursor, Integer size)` (`@Transactional`) and `count()` (`readOnly`). It loads visits, patients, doctors, answers and voids in one query each per page, never one per row. The queries name `DISPUTED` as a literal, not a parameter: Postgres uses the partial index only then.
- [ ] **Step 5: Use the one definition in `DisputeAnswers.onCorrection`:** replace its own walk over answers and voids with `reviews.findUnanswered(VisitVersions.family(visits, original))`.
- [ ] **Step 6: Name both endpoints in `AuthorizationCoverageTest`, regenerate the contract, and run** `ClinicReportIT,VisitDisputeIT,PatientAccessLogIT,AppRoleGrantsIT`, then the unit tests. Expected: PASS; `VisitDisputeIT` unchanged.
- [ ] **Step 7: Commit** `feat(review): the administrator lists and counts patients' reports`

### Task 2: Withdrawing a visit from its report (API)

**Files:**
- Modify: `visit/VisitService.java`, `web/VisitController.java`, `web/dto/VoidVisitRequest.java`, `docs/api/contract.txt` (generated)
- Test: `src/test/java/com/carepath/web/VisitWithdrawIT.java`, `web/VisitVoidIT.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `VisitVersions.family`, `DisputeAnswers.{isReported,rejectOwnReport,onVoid}`.
- Produces:
  - `POST /api/v1/visits/{id}/dispute/withdraw`, body `VoidVisitRequest(reason)`, answers 204. `VisitService.withdraw(long visitId, VoidVisitRequest request)`.
  - `VoidVisitRequest` strips its reason in the compact constructor, as `AnswerDisputeRequest` does: the patient reads this text, so whitespace of any kind isn't a reason.

- [ ] **Step 1: Write the failing tests** in `VisitWithdrawIT`:
  - `withdrawing_voidsEveryStandingVersion_andAnswersEachReport`: original reported, corrected, correction reported, corrected again. Withdrawing from the middle version leaves three `voided_visit` rows with the same reason and one `WITHDRAWAL` answer on each of the two reports; the unanswered count is 0.
  - `aVersionVoidedBefore_keepsItsOwnReason`, and gets no second row.
  - `thePatient_readsTheWithdrawalAndNoClinicalText`: the portal list shows the visit as withdrawn, `version_only` false, with the reason as the answer.
  - `aReportThatIsNotThere_is404`: unknown id, another clinic's, a confirmed visit, a visit nobody reported → `DISPUTE_NOT_FOUND`, nothing written.
  - `aReportedVersionAlreadyVoided_is409`: `VISIT_ALREADY_VOIDED`, nothing written.
  - `anAdminWhoIsThePatient_is409`: `OWN_REPORT`, nothing written.
  - `aBlankOrLongReason_is400`: `""`, `"\u2003"`, 1,001 characters; 1,000 pass.
  - `onlyAnAdmin_canWithdraw`: doctor, nurse and receptionist get 403.
  - `withdrawing_writesOneAuditRow`: one `VOID_VISIT` row, however many versions.
  - `twoAtOnce_oneWins`: two threads; one 204, one 409 `VISIT_ALREADY_VOIDED`, one void row per version, one answer per report. Follow `ClinicStaffRevokeConcurrencyIT`.
  - In `VisitVoidIT`: `aReasonOfOnlyWhitespace_is400` with `"\u2003"`.
- [ ] **Step 2: Run** `-Dit.test=VisitWithdrawIT+VisitVoidIT`. Expected: FAIL, 404 without a code on the new route.
- [ ] **Step 3: Implement.** Order of checks: 404, already voided, own report. Take the insert with its `ux_voided_visit_visit` handling out of `voidVisit` into one private method both use. Void the versions in id order, so two withdrawals wait for each other and can't deadlock.
- [ ] **Step 4: Name the endpoint in `AuthorizationCoverageTest`, regenerate the contract, and run** `VisitWithdrawIT,VisitVoidIT,VisitDisputeIT,PortalVisitsIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): an administrator withdraws a reported visit`

### Task 3: The Reports page

**Files:**
- Create: `frontend/src/api/reports.ts`, `screens/reports/ReportsPage.tsx`
- Modify: `App.tsx`, `state/staffSession.tsx`, `screens/staff/StaffLayout.tsx`, `components/admin/{AppHeader,Icons}.tsx`, `api/visits.ts` (export `toAnswer`), `screens/patients/VisitReport.tsx`, `i18n/messages.ts`, `styles/admin.css`
- Test: `api/reports.test.ts`, `screens/reports/reports.test.tsx`, `screens/staff/staff-admin.test.tsx`

**Interfaces:**
- Consumes: Task 1's two endpoints.
- Produces:
  - `reportsApi.list({ unanswered, cursor? }): Promise<{ items: Report[]; nextCursor: string | null }>`, `reportsApi.count(): Promise<number>`; `Report` is `DisputeReport` in camelCase.
  - Route `/staff/reports`, `StaffGate allow={['ADMIN']}`. The All tab is `?show=all`.
  - `NavItem.count?: number`, shown like a tab's count and hidden at 0. Menu order: Patients, Reports, Staff. No Reports item while the clinic waits for review.
  - `useStaffSession()`: `openReports: number | null` and `refreshOpenReports(): Promise<void>`. `StaffLayout` calls it on each page for an administrator of a clinic that isn't pending; a failed read keeps the last number and shows nothing.
  - `Reported` takes `{ reason, detail }` instead of a whole review, and `Answers({ answers, when })` comes out of `VisitReport`, so both screens draw them the same way.

Copy (`reports.*`):

| Key | en | ar |
|---|---|---|
| `nav`, `title` | Reports | البلاغات |
| `intro` | Visits that patients say are wrong. The patient reads your answer in the portal. | زيارات المرضى بيقولوا إن فيها غلط. المريض بيقرا ردك في البوابة. |
| `tabs` | Which reports | أنهي بلاغات |
| `tab.unanswered` | Unanswered | مستنية رد |
| `tab.all` | All | الكل |
| `navCount` | {n} unanswered | {n} مستنية رد |
| `file` | File {n} | ملف {n} |
| `reportedAt` | Reported {date} | اتبلّغ عنها {date} |
| `waiting` | Waiting for an answer | مستنية رد |
| `withdrawn` | Withdrawn | اتسحبت |
| `more` | Show more | اعرض أكتر |
| `empty.unanswered` | No report is waiting for an answer. | مفيش بلاغ مستني رد. |
| `empty.all` | No patient has reported a visit. | مفيش مريض بلّغ عن زيارة. |

- [ ] **Step 1: Write the failing tests:**
  - api: both calls' addresses and the mapping, absent fields as `null`.
  - `shows each report without a clinical field`, in English and Arabic: file, visit date, doctor, reason, the patient's words in `<bdi>`, answers with author, and the tags Waiting, Correction (with its date) and Withdrawn.
  - `Show more adds the next page and disappears on the last`; focus moves to the first new report; a failed next page keeps the list and offers Retry.
  - `a late answer of the other tab is ignored`: hold Unanswered's response, switch to All, release it: only All's reports show.
  - `the menu shows the number`, read as "Reports, 3 unanswered"; at 0 no number; for a doctor and for a pending clinic no Reports item and no request.
  - `a failed list offers Retry`; `each tab has its empty line`; `a doctor who opens /staff/reports lands on Patients`.
- [ ] **Step 2: Run** `npx vitest run src/api/reports.test.ts src/screens/reports`. Expected: FAIL, module not found.
- [ ] **Step 3: Implement**, in the pattern of `PlatformClinics` (tabs, `Skeleton`, `Empty`, `ErrorRetry`). Each report is an `<article>` in a list, not a table row: its texts are long. The visit's date is in the browser's zone, with `VisitsPanel`'s format.
- [ ] **Step 4: Run** `npm test && npm run typecheck`. Expected: PASS, the patient file's tests unchanged.
- [ ] **Step 5: Commit** `feat(reports): the administrator's Reports page`

### Task 4: Reply and withdraw from the page

**Files:**
- Create: `frontend/src/screens/reports/WithdrawDialog.tsx`
- Modify: `screens/patients/{ReplyDialog,VisitsPanel}.tsx`, `screens/patients/visitShared.ts`, `screens/reports/ReportsPage.tsx`, `api/reports.ts`, `i18n/messages.ts`
- Test: `api/reports.test.ts`, `screens/reports/reports.test.tsx`, `screens/patients/visits.test.tsx`

**Interfaces:**
- Consumes: `visitsApi.answer`, Task 2's endpoint, Task 3's page.
- Produces:
  - `reportsApi.withdraw(visitId: number, reason: string): Promise<void>`.
  - `ReportedVersion { visitId, visitDatetime, correctedAt: string | null, voided: boolean, reason, detail }` in `visitShared.ts`. `ReplyDialog` takes it instead of a `Visit | Amendment`; its head (dates, tags, the patient's words) becomes a component `WithdrawDialog` uses too. On the Reports page its Voided tag reads `reports.withdrawn`, like the list; in the patient file it stays `patients.visits.review.voided`.

Copy (`reports.*`):

| Key | en | ar |
|---|---|---|
| `withdraw` | Withdraw the visit | اسحب الزيارة |
| `withdraw.title` | Withdraw this visit? | تسحب الزيارة دي؟ |
| `withdraw.body` | The visit and all its corrections leave the patient's file. You can't undo this. | الزيارة وكل تصحيحاتها هتخرج من ملف المريض. ومش هتقدر ترجع فيها. |
| `withdraw.reason` | Reason | السبب |
| `withdraw.hint` | The patient reads this in the portal. Don't write the diagnosis here. | المريض هيقرا ده في البوابة. متكتبش التشخيص هنا. |
| `withdraw.confirm` | Withdraw | اسحب |
| `done.reply` | Reply sent. | الرد اتبعت. |
| `done.withdraw` | The visit was withdrawn. | الزيارة اتسحبت. |
| `error.VISIT_ALREADY_VOIDED` | This visit was already withdrawn. | الزيارة دي اتسحبت قبل كده. |
| `error.OWN_REPORT` | You made this report as a patient, so a colleague has to handle it. | البلاغ ده انت اللي عملته كمريض، فلازم زميل يتعامل معاه. |

- [ ] **Step 1: Write the failing tests:**
  - `a reply is sent, the list and the number are read again, and focus lands on "Reply sent."` (a `role="status"` line above the list).
  - `withdrawing asks first, says it can't be undone, and needs a reason`: Withdraw is disabled until the reason has text; the dialog names the report as the reply window does.
  - `after withdrawing, the report leaves Unanswered`, and stays under All with the Withdrawn tag, a Reply button and no Withdraw button.
  - `VISIT_ALREADY_VOIDED closes the dialog, shows its line and reads the list again`; `OWN_REPORT` and a network failure keep the dialog and the text.
  - `a double click sends one request`; Escape doesn't close the dialog while it is sending.
  - `each report's buttons can be told apart by ear`: named with the file number and the visit's date.
- [ ] **Step 2: Run them.** Expected: FAIL, no "Reply" button on the page.
- [ ] **Step 3: Implement.** The confirm button uses the style `RemoveStaffDialog` uses for its own.
- [ ] **Step 4: Run** `npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS, the patient file's reply tests with only their set-up changed.
- [ ] **Step 5: Commit** `feat(reports): reply to a report and withdraw its visit`

### Task 5: Documents, full checks, review

**Files:** Modify `docs/port/PORT-CHECKLIST.md`, `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md`, the spec (its "Calls made" section).

- [ ] **Step 1:** Tick REV-R12, REV-R13 and REV-R14 with the tests that prove them; mark A6 done in the roadmap; add "Calls made for PR 2" from this plan to the spec.
- [ ] **Step 2:** Run the whole backend suite in the default, alphabetical and reverse order, and the whole frontend check. Expected: all pass.
- [ ] **Step 3:** Look at the page in Chromium with a stubbed API: Arabic and English, 1280 and 390 px, both tabs, both dialogs, a 1,000-character report. No sideways scroll, no console error, Tab stays in the dialogs.
- [ ] **Step 4:** Update the draft PR from the template, saying why the contract changed.
- [ ] **Step 5:** A fresh reviewer agent reads the whole range with this plan's Review Focus. Fix Critical and Important findings test-first; list every finding in the PR.

## Calls made while planning

- **A correction still counts as an answer**, as the spec says. A doctor's small correction therefore takes a report out of Unanswered. It stays under All with the correction's reason, and the patient can report the new version.
- **Withdrawing starts from a version that still stands.** If the reported version was voided through the API while a correction of it stands, the page offers Reply only. No screen can make that state.
- **File number, no name.** The spec lists the file number; the name isn't needed to judge a report.
- **The number is read on each page change**, not live. Notices are deferred (D15).
