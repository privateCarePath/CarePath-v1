# Review and dispute (A6, PR 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A patient confirms or reports a visit in the portal, a doctor sees it on the visit and answers, and the patient reads the answer.

**Architecture:** Two append-only tables (`V14`) and a new package `com.carepath.review`. The patient's side binds no clinic, so it reads and inserts through a native repository that hangs off the account's links, like `PortalVisitRepository`. The clinic's side uses tenant-scoped entities. Replies, corrections and voids all write the same answer row through one class, `DisputeAnswers`.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, Testcontainers, MockMvc; React + TypeScript + Vite + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-23-review-dispute-design.md` (this plan is its PR 1).

## Global Constraints

- No national ID in any column, log, URL, response or `toString`. No diagnosis, notes or patient's words in a `toString` or log either.
- Another clinic's visit, and one the patient can't see, answer 404 `VISIT_NOT_FOUND`, never 403.
- Every endpoint is named in `AuthorizationCoverageTest`; `@PreAuthorize` on both controller and service.
- Request bodies are records with `@Valid`: words and replies `@Size(max = 1000)`; a reply is `@NotBlank`.
- Merged migrations are never edited. New one here: `V14__visit_reviews.sql`, with conditional `carepath_app` grants, SELECT and INSERT only.
- Audit rows are written in the action's own transaction. The portal's read allowance is spent before the transaction starts.
- An answer the patient reads never names a staff member. A withdrawn version never carries its diagnosis, notes or correction reason.
- Screen copy in both `ar` (Egyptian dialect) and `en`; clinical and typed text in its own `<bdi>`; CSP `'self'` only.
- After a task that changes an endpoint or an error code: `mvn -q -B -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. The doctor **corrects the visit while the patient is reading it**: the patient's answer is refused with 409 `VISIT_CHANGED`, nothing is written, and the page shows the new version. Tests in Tasks 2 and 5.
2. **Two tabs or a double click**: one review, one audit row, and the second tab shows the saved review, not a dead end. Tests in Tasks 2 and 5.
3. A **reported correction is voided and the original still stands**: the original is current again and can be reviewed; the correction leaves one withdrawn line with no clinical text. Test in Task 3.
4. A **voided original with a correction that stands**: the doctor's Correct button corrects the standing version (correcting the original would be refused), starting from its text. Test in Task 6.
5. A **doctor who is also the patient** answers their own report by replying: refused with 409 `OWN_REPORT`. Test in Task 4.

---

### Task 1: `V14`: reviews and answers

**Files:**
- Create: `src/main/resources/db/migration/V14__visit_reviews.sql`
- Test: `src/test/java/com/carepath/migration/V14VisitReviewsIT.java`

**Interfaces:**
- Produces:
  - `visit_review(id, facility_id → facility, visit_id → visit, state VARCHAR(20), dispute_reason VARCHAR(40) NULL, dispute_detail TEXT NULL, created_by_account_id → patient_account, created_at)`; unique `ux_visit_review_visit (visit_id)`; `ck_visit_review_state`, `ck_visit_review_reason` (CONFIRMED: no reason, no detail; DISPUTED: one of the four reasons, a detail that is NULL or not blank, and not NULL for OTHER); index `ix_visit_review_facility (facility_id, created_at DESC)`.
  - `visit_review_response(id, facility_id, visit_review_id → visit_review, responding_staff_id → app_user, responded_as VARCHAR(20) IN ('ADMIN','DOCTOR'), kind VARCHAR(20) IN ('REPLY','CORRECTION','WITHDRAWAL'), body TEXT not blank, created_at)`; index `ix_visit_review_response_review (visit_review_id, id)`.
  - Every column NOT NULL unless marked. Both tables use the existing trigger function `carepath_reject_visit_mutation()`.

- [ ] **Step 1: Write the failing tests:** `aVisitIsReviewedOnce`; `aConfirmationWithAReason_isRefused`; `aReportWithoutAReason_isRefused`; `otherWithoutWords_isRefused` (NULL and `'  '`); `aBlankAnswer_isRefused`; `updateAndDelete_failAtTheDatabase` (both tables, message contains `append-only`).
- [ ] **Step 2: Run** `-Dit.test=V14VisitReviewsIT`. Expected: FAIL, `relation "visit_review" does not exist`.
- [ ] **Step 3: Write the migration**, in the style of `V11`.
- [ ] **Step 4: Run it with `AppRoleGrantsIT` and `V11VisitsIT`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): V14, visit reviews and the clinic's answers`

### Task 2: The patient confirms or reports (API)

**Files:**
- Create: `src/main/java/com/carepath/review/{ReviewState,DisputeReason}.java`, `portal/PortalReviewService.java`, `repository/PortalReviewRepository.java`, `web/dto/{DisputeVisitRequest,PortalReview,PortalAnswer}.java`
- Modify: `web/PortalController.java`, `portal/PortalVisitService.java`, `audit/AuditAction.java`, `service/DomainError.java`, `security/RateLimitPolicy.java` (javadoc)
- Test: `src/test/java/com/carepath/web/PortalReviewIT.java`, `security/AuthorizationCoverageTest.java`; regenerate the contract

**Interfaces:**
- Consumes: Task 1's tables; `PortalVisitRepository.findVisible(accountId)`; `VisitNesting`.
- Produces:
  - `POST /api/v1/portal/visits/{id}/confirm`, no body, and `POST /api/v1/portal/visits/{id}/dispute` `DisputeVisitRequest(@NotNull DisputeReason reason, @Size(max = 1000) String detail)`; both 201 with `PortalReview(ReviewState state, DisputeReason reason, String detail, OffsetDateTime reviewedAt, List<PortalAnswer> answers)`.
  - `PortalAnswer(String kind, String body, OffsetDateTime createdAt)`.
  - `PortalReviewRepository.insert(...)`: `INSERT … ON CONFLICT (visit_id) DO NOTHING`, returns the row count; 0 means already reviewed.
  - `PortalVisitService.spendOneRead(long accountId)` becomes package-private, shared by both services.
  - `DomainError`: `VISIT_ALREADY_REVIEWED(409)`, `VISIT_CHANGED(409)`, `DISPUTE_DETAIL_REQUIRED(400)`. `AuditAction`: `PATIENT_REVIEW_CONFIRMED`, `PATIENT_REVIEW_DISPUTED`.
- Order of checks: allowance, then detail, then in one transaction: visible (404), newest version of its nested group (409 `VISIT_CHANGED`), insert (409 `VISIT_ALREADY_REVIEWED`), audit row.

- [ ] **Step 1: Write the failing tests** in `PortalReviewIT`
  - `confirm_writesOneReview_andOnePatientRow`; `dispute_keepsTheReasonAndTheWords_andTheVisitRowIsUnchanged` (compare `row_to_json` before and after).
  - `aSecondReview_is409_andWritesNothing`; `twoAtOnce_oneWins` (two threads: one 201, one 409, one review, one audit row).
  - `aCorrectedVisit_canOnlyBeReviewedAtItsNewestVersion`: the original's id is 409 `VISIT_CHANGED`, the correction's id is 201, also when the original was reviewed earlier.
  - `aVisitThePatientCannotSee_is404_withNothingWritten`: unlinked clinic, removed access, hidden, voided, another person's, unknown id; the same body for each, also when it was already reviewed.
  - `otherWithoutWords_is400`, `wordsOver1000_are400`, `anUnknownReason_is400`, `aStaffToken_isRefused`.
  - `aReview_spendsTheReadAllowance`: 30 reads, then a confirm is 429 and writes nothing.
- [ ] **Step 2: Run it.** Expected: FAIL with 404s or missing routes.
- [ ] **Step 3: Implement**, add both routes to `AuthorizationCoverageTest`, regenerate the contract.
- [ ] **Step 4: Run `PortalReviewIT`, `PortalVisitsIT`, `AuthorizationCoverageTest`, `ApiContractTest`, `TenantArchitectureTest`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): a patient confirms or reports a visit`

### Task 3: The patient reads the review, the answers and a withdrawn visit (API)

**Files:**
- Modify: `repository/PortalVisitRepository.java`, `portal/PortalVisitRow.java`, `portal/PortalVisitService.java`, `repository/PortalReviewRepository.java`, `web/dto/{PortalVisitResponse,PortalCorrection}.java`
- Test: `src/test/java/com/carepath/web/PortalVisitsIT.java`; regenerate the contract

**Interfaces:**
- Produces: `PortalVisitResponse` gains `PortalReview review` (null when not reviewed) and `boolean withdrawn`, last fields; `PortalCorrection` gains `PortalReview review`, last field. `PortalVisitRow.isWithdrawn()`. `PortalReviewRepository.findReviews(accountId)` and `findAnswers(accountId)`, both starting from the account's active links.
- The query also returns a voided version when it has a `DISPUTED` review. Withdrawn versions nest only among themselves, apart from the ones that stand, and the two sets are then merged newest first. A withdrawn entry has null `diagnosis`, `notes`, `correction_reason` (and a correction's `reason`), and `has_notes` false.
- `visit` runs in the same `REPEATABLE_READ` template as `list`, because it now takes three queries.

- [ ] **Step 1: Write the failing tests**
  - `aReview_showsUnderTheVersionItBelongsTo_withItsAnswers` (answers inserted by SQL, oldest first, no staff name or id in the body).
  - `aReportedAndVoidedVisit_leavesAWithdrawnLine_withoutClinicalText`: in the list and at its own id; the body contains neither the diagnosis nor the notes.
  - `aVoidedVisitNobodyReported_staysOut` and `aConfirmedAndVoidedVisit_staysOut`.
  - `aReportedCorrectionIsVoided_theOriginalStandsAgain`: the original is listed with no corrections and confirming it is 201; the correction is a separate withdrawn entry.
  - `aRemovedClinic_takesItsReviewsAndWithdrawnVisitsAway`.
- [ ] **Step 2: Run `PortalVisitsIT`.** Expected: the new tests FAIL.
- [ ] **Step 3: Implement**, regenerate the contract.
- [ ] **Step 4: Run `PortalVisitsIT`, `PortalVisitsSnapshotIT`, `PortalReviewIT`, `PortalVisitRateLimitTest`, `ApiContractTest`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): the patient reads the clinic's answer, also when a visit is withdrawn`

### Task 4: The clinic sees the report and answers (API)

**Files:**
- Create: `review/{VisitReview,VisitReviewResponse,AnswerKind,DisputeAnswers,VisitDisputeService}.java`, `repository/{VisitReviewRepository,VisitReviewResponseRepository}.java`, `web/dto/{VisitReviewView,DisputeAnswerView,VisitVoidView,AnswerDisputeRequest}.java`
- Modify: `visit/VisitService.java`, `visit/VisitViews.java`, `repository/VisitRepository.java`, `web/VisitController.java`, `web/dto/{VisitResponse,Amendment}.java`, `audit/AuditAction.java`, `service/DomainError.java`
- Test: `src/test/java/com/carepath/web/VisitDisputeIT.java`, `web/VisitHistoryIT.java`, `security/AuthorizationCoverageTest.java`; regenerate the contract

**Interfaces:**
- Produces:
  - `POST /api/v1/visits/{id}/dispute/responses` `AnswerDisputeRequest(@NotBlank @Size(max = 1000) String body)` → 201 `DisputeAnswerView(long id, AnswerKind kind, String body, String authorName, OffsetDateTime createdAt)`; `hasAnyRole('DOCTOR','ADMIN')`.
  - `VisitResponse` and `Amendment` gain, as last fields, `VisitReviewView review` = `(ReviewState state, DisputeReason reason, String detail, OffsetDateTime reviewedAt, List<DisputeAnswerView> answers)` and `VisitVoidView voided` = `(String reason, OffsetDateTime voidedAt)`; both null when there is none.
  - `DisputeAnswers.onCorrection(Visit original, long staffId, String reason)`: one `CORRECTION` answer for each unanswered report on any version of the visit. `DisputeAnswers.onVoid(long visitId, long staffId, String reason)`: one `WITHDRAWAL` answer when that version was reported.
  - `VisitRepository.findVisitHistory` also returns voided versions with a `DISPUTED` review.
  - `DomainError`: `DISPUTE_NOT_FOUND(404)`, `OWN_REPORT(409)`. `AuditAction`: `CLINIC_ANSWERED_DISPUTE`.
- `responded_as` is `DOCTOR` when the caller has an active doctor grant, else `ADMIN` when they hold that role. A doctor whose grant ended and who isn't an administrator gets `DOCTOR_GRANT_REQUIRED`.

- [ ] **Step 1: Write the failing tests**
  - `VisitDisputeIT`: `aDoctorReplies_andThePatientReadsIt_withoutAName`; `anAdminReplies_andReadsNoClinicalText`; `severalReplies_areKeptInOrder`; `aReplyToAVisitNobodyReported_is404` (none, and confirmed); `anotherClinicsReport_is404`; `aNurseAndAReceptionist_are403`; `aRevokedDoctor_writesNothing`; `aDoctorAnsweringTheirOwnReport_is409`; `aReply_writesOneAuditRow`; `aBlankReply_is400`.
  - `correcting_answersEveryOpenReportOfThatVisit_once` (a report on the original and one on its correction; an already answered report gets none; another visit's report gets none).
  - `voidingAReportedVersion_answersIt_alsoWhenAnsweredBefore`; `voidingAVisitNobodyReported_writesNoAnswer`.
  - `VisitHistoryIT`: `aReportedVisit_carriesItsReportAndAnswers`; `aConfirmedVisit_saysSo`; `aVoidedAndReportedVisit_staysWithBothMarkers`, also as a correction under its original; `history_leavesOutAVoidedVisit` stays as it is.
- [ ] **Step 2: Run both.** Expected: the new tests FAIL.
- [ ] **Step 3: Implement.** Reviews, answers and voids of a history are read in one query each. Add the route to `AuthorizationCoverageTest`; regenerate the contract.
- [ ] **Step 4: Run them with `VisitAmendIT`, `VisitVoidIT`, `PortalVisitsIT`, `ApiContractTest`, `AuthorizationCoverageTest`, `TenantArchitectureTest`, `VisitNestingTest`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): doctors see a patient's report and answer it`

### Task 5: The patient's screens

**Files:**
- Create: `frontend/src/screens/portal/ReviewVisit.tsx` (the two buttons and both dialogs)
- Modify: `frontend/src/api/portal.ts`, `screens/portal/{PortalVisits,PortalVisitPage,visitParts}.tsx`, `screens/portal/shared.ts`, `i18n/messages.ts`, `styles/admin.css`
- Test: `frontend/src/screens/portal/visits.test.tsx`, `frontend/src/api/portal.test.ts`

**Interfaces:**
- Consumes: Tasks 2 and 3.
- Produces: `portalApi.confirm(id): Promise<PortalReview>`, `portalApi.dispute(id, {reason, detail?}): Promise<PortalReview>`; `newestVersion(visit)` in `screens/portal/shared.ts` = the last correction, else the visit.

- [ ] **Step 1: Write the failing tests**
  - `the newest version waits for a check`: the buttons send the last correction's id, not the visit's. No buttons on a reviewed or withdrawn visit, and the page then shows the review.
  - `confirming asks first`: nothing is sent before the dialog's own button; one press sends one request.
  - `a report needs a reason, and words for "Something else"`: the send button is off until then.
  - `a visit corrected meanwhile`: 409 `VISIT_CHANGED` closes the dialog, says that the doctor corrected the visit, and loads it again.
  - `already reviewed in another tab`: 409 `VISIT_ALREADY_REVIEWED` loads the visit again and shows the saved review.
  - `the patient's words stay when sending fails`: a network error and a 429 keep the dialog and its text.
  - `the list says what each visit is waiting for`: the three tags; an answer under its report; a withdrawn line with no "Open the visit" button.
- [ ] **Step 2: Run** `npx vitest run src/screens/portal src/api/portal.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement.** Reasons are radio buttons in a `fieldset`, as in `NewPatientDialog`. Copy, `en` / `ar`:
  - "This is right" / "دي صح"; "Something's wrong" / "فيها حاجة غلط"; "You can't change this later." / "مش هتقدر تغيّر ده بعدين."
  - The reasons as in the spec / "مكنتش في العيادة اليوم ده", "كنت هناك، بس المكتوب غلط", "اللي كشف عليّا دكتور تاني", "حاجة تانية"; "What should the clinic know?" / "تحب العيادة تعرف إيه؟"
  - "Waiting for your check" / "مستنية مراجعتك"; "You confirmed this" / "انت أكّدت الزيارة دي"; "You reported a problem" / "انت بلّغت عن مشكلة"; "The clinic withdrew this visit" / "العيادة سحبت الزيارة دي"; "The clinic answered" / "العيادة ردّت".
- [ ] **Step 4: Run them, then the whole frontend check from `CLAUDE.md`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): confirm a visit or report it`

### Task 6: The doctor's screens

**Files:**
- Create: `frontend/src/screens/patients/ReplyDialog.tsx`
- Modify: `frontend/src/api/visits.ts`, `screens/patients/{VisitsPanel,CorrectVisitDialog}.tsx`, `screens/patients/visitShared.ts`, `i18n/messages.ts`, `styles/admin.css`
- Test: `frontend/src/screens/patients/visits.test.tsx`, `frontend/src/api/visits.test.ts`

**Interfaces:**
- Consumes: Task 4.
- Produces: `visitsApi.answer(visitId, body): Promise<DisputeAnswer>`; `standing(visit)` in `visitShared.ts` = `{ target: number; text: Visit | Amendment } | null`: the visit's id with its newest standing text; when the visit is voided, its newest standing correction for both; null when nothing stands.

- [ ] **Step 1: Write the failing tests**
  - `a report shows its reason, the patient's words, and the answers with their author`; `a confirmed visit says so`; `a voided and reported visit shows both tags`.
  - `Reply sends to the reported version` and reloads; a failure keeps the text; `OWN_REPORT` shows its own line.
  - `Correct works on the version that stands`: a voided original with a standing correction sends the correction's id and starts from its text; a voided last correction starts from the version before it; no button when nothing stands.
- [ ] **Step 2: Run** `npx vitest run src/screens/patients src/api/visits.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement.** Copy, `en` / `ar`: "Patient confirmed" / "المريض أكّد"; "Patient reported a problem" / "المريض بلّغ عن مشكلة"; "Voided" / "اتلغت"; "Reply" / "رد"; "The patient reads this in the portal, and you can't change it later." / "المريض هيقرا ده في البوابة، ومش هتقدر تغيّره بعدين."
- [ ] **Step 4: Run them, then the whole frontend check from `CLAUDE.md`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(review): the patient file shows a report and takes a reply`

### Task 7: Documents, checks and the pull request

- [ ] **Step 1:** In `docs/port/PORT-CHECKLIST.md`, tick what this PR ports in §8 and VIS-R11, each with its test; mark the two routes that aren't ported, REV-R2 and REV-R3; close Unknown #11 with D20. Leave the administrator's rows open.
- [ ] **Step 2:** The whole backend suite, also in alphabetical and in reverse order (`-Dfailsafe.runOrder=alphabetical`, `reversealphabetical`), and the whole frontend check. Expected: all PASS.
- [ ] **Step 3:** Look at every changed screen in a browser with a stubbed API: `ar` and `en`, 1280 and 390 px, keyboard focus in each dialog. Expected: nothing scrolls sideways, no console error.
- [ ] **Step 4:** Update the draft PR from the template, saying why the contract changed.
- [ ] **Step 5:** A fresh reviewer agent reads the whole range with this plan's Review Focus. Fix Critical and Important findings test-first; list every finding in the PR.
