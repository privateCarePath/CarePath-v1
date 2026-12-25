# Doctor licence check: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A doctor sends their syndicate number, the CarePath operator checks it, and until then the server refuses every change only a doctor can make.

**Architecture:** One table, `doctor_licence`, holds a row per request. A small `licence` package owns it: the doctor's side, the operator's side, and one gate that the visit, report, portal and file-link services call. The state is read from the database on each request, never from the token. The operator's decisions go into the existing platform audit log.

**Tech Stack:** Java 21, Spring Boot 3.5, Postgres 16, Redis; React 18 + TypeScript + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-25-doctor-licence-design.md`

## Global Constraints

- Rules LIC-1 to LIC-15, the word table and the API table of the spec bind every task. Error codes: `DOCTOR_NOT_VERIFIED` 403, `LICENCE_VERIFIED` 409, `LICENCE_CHANGED` 409, `LICENCE_CHECKS_REQUIRED` 400, and `LICENCE_NOT_FOUND` 404 for an unknown request.
- Number: folded to ASCII digits and trimmed in the DTO's compact constructor, then `@NotBlank @Size(max = 40) @Pattern("^(?:[ -]*[0-9A-Za-z]){3,12}[ -]*$")`. Reasons: `@NotBlank @Size(max = 500)`, trimmed.
- The number is in no log, no error answer and no `toString` (DTOs, entity and views redact it). Every answer that holds one is `Cache-Control: no-store`.
- `doctor_licence` isn't tenant-filtered (`clinic_id`, like `staff_role`). Every query names a login, or is the operator's.
- Every endpoint is named in `AuthorizationCoverageTest`. `GET` and `PUT /api/v1/me/licence` also go in `PendingClinicSetup`, its test and `PendingClinicGateIT`.
- Limit: `carepath.security.rate-limit.staff-licence`, 5 per hour, bucket `staff-licence`, key `user:<id>`, fail closed. Added to the table in `RateLimitPolicy`'s comment.
- `docs/api/contract.txt` is regenerated in each task that changes the API, never edited by hand.
- Screen words exactly as in the spec, in `ar` and `en`. Names, numbers and reasons sit in `<bdi>`.
- Test first. Each task ends with its own tests green; the whole suites run in Task 7.

## Review Focus

1. The doctor changes the number while the operator has the page open: the decision is refused, the page loads again, and the ticks are cleared. (Task 4 and Task 6)
2. A verification is withdrawn while the doctor types a visit: the save is refused, and the typed text stays. (Task 5)
3. A national ID typed as the number, with spaces, dashes or Arabic digits: refused, stored nowhere, logged nowhere, not repeated in the answer. (Task 2)
4. A login that was rejected and then sent again appears in one tab only, Waiting. (Task 4)
5. The licence can't be read (network, old server): the staff pages work as before, and the server still decides. (Task 5)

---

### Task 1: The table, its rows and the test fixtures

**Files:**
- Create: `src/main/resources/db/migration/V19__doctor_licence.sql`
- Create: `src/main/java/com/carepath/licence/DoctorLicence.java`, `Syndicate.java`, `LicenceState.java`, `DoctorLicenceRepository.java`
- Modify: `domain/PlatformAdminAuditAction.java`, `domain/PlatformAdminAuditLog.java`, `service/PlatformAdminAuditWriter.java`, `repository/PlatformAdminAuditLogRepository.java`
- Modify: `src/test/java/com/carepath/support/StaffFixtures.java`
- Test: `src/test/java/com/carepath/migration/V19DoctorLicenceIT.java`, `AppRoleGrantsIT`

**Interfaces — produces:**
- `enum Syndicate { DOCTORS, DENTISTS, PHYSIOTHERAPISTS }`, `enum LicenceState { PENDING, VERIFIED, REJECTED, WITHDRAWN, REPLACED }`
- `DoctorLicence`: `id, clinicId, appUserId, syndicate, number, numberKey` (generated, read only), `state, submittedAt, decidedAt, reason`; `new DoctorLicence(long clinicId, long appUserId, Syndicate, String number)`
- `PlatformAdminAuditAction.DOCTOR_VERIFY, DOCTOR_REJECT, DOCTOR_WITHDRAW`; `PlatformAdminAuditWriter.recordLicenceDecision(action, long platformAdminId, long clinicId, long licenceId, String reason)`
- `StaffFixtures`: an ACTIVE doctor (`member`, `grant`, `alsoIn`) is verified, with a number of its own; `Member uncheckedDoctor(long clinicId)`; `long licence(Member, String state, String number)`

- [ ] **Step 1: Failing tests** in `V19DoctorLicenceIT`:
  - `twoOpenRequestsOfOneLogin_areRefused`: PENDING + PENDING, and VERIFIED + PENDING, violate `ux_doctor_licence_open`; REJECTED + PENDING is allowed.
  - `theKeyIgnoresSpellings`: `'٢٠٤ ٤١٧-a'` has key `204417A`.
  - `aKeyOutside3To12_isRefused`: `'12'` and a 14-digit number violate `ck_doctor_licence_number`.
  - `aRejectedOrWithdrawnRow_needsAReason`.
  - `aLicenceDecision_namesItsRequest`: a `DOCTOR_VERIFY` audit row without `doctor_licence_id` is refused; a `VERIFY` row with one is refused.
  - `anExistingDoctor_isNotVerified`: migrate to 18, insert a doctor, migrate on (as `V18StaffEmailResetIT` does): no `doctor_licence` row, and the old audit rows are unchanged.
- [ ] **Step 2: Run** `mvn -q -B -Dit.test=V19DoctorLicenceIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: FAIL, relation `doctor_licence` does not exist.
- [ ] **Step 3: Write V19.** Columns as above: `number VARCHAR(40)`, `number_key VARCHAR(40) GENERATED ALWAYS AS (carepath_license_key(number)) STORED`, `state VARCHAR(10)` with its CHECK, foreign keys to `facility` and `app_user`. `ck_doctor_licence_number`: `number_key ~ '^[0-9A-Z]{3,12}$'`. `ck_doctor_licence_decided`: decided rows (`VERIFIED`, `REJECTED`, `WITHDRAWN`) have `decided_at`; `REJECTED` and `WITHDRAWN` have a reason. `ux_doctor_licence_open` on `app_user_id` where state in (`PENDING`, `VERIFIED`); indexes on `(app_user_id, id DESC)`, `(syndicate, number_key)` and `(state, submitted_at, id)`. `platform_admin_audit_log`: nullable `doctor_licence_id BIGINT` (no foreign key, as its other ids), the action list of the newest migration that sets it plus the three, a CHECK that the column is set exactly for those three, an index on it. Conditional grants: SELECT, INSERT, UPDATE and the sequence.
- [ ] **Step 4: Entity, repository, audit, fixtures.** `StaffFixtures` inserts the licence only when `to_regclass('doctor_licence')` isn't null, because the older migration tests use it on old schemas. `PlatformAdminService.detail` reads only rows whose `doctor_licence_id` is null.
- [ ] **Step 5: Run** the V19 test, `AppRoleGrantsIT`, `V18StaffEmailResetIT`, `V6PlatformReinviteIT` and `PlatformFacilityDetailIT`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(licence): a doctor's licence requests (V19)`

### Task 2: The doctor's side, and the administrator's line

**Files:**
- Create: `licence/MyLicenceService.java`, `licence/LicenceStatus.java`, `web/MyLicenceController.java`, `web/dto/MyLicenceResponse.java`, `web/dto/SendLicenceRequest.java`
- Modify: `service/DomainError.java`, `security/CarePathSecurityProperties.java`, `security/RateLimitPolicy.java` (comment), `security/PendingClinicSetup.java`, `web/dto/StaffMemberResponse.java`, `service/StaffMemberService.java`
- Test: `web/MyLicenceIT.java`, `web/dto/SendLicenceRequestTest.java`, `StaffMemberIT`, `AuthorizationCoverageTest`, `PendingClinicSetupTest`, `PendingClinicGateIT`

**Interfaces — produces:**
- `enum LicenceStatus { NOT_SENT, PENDING, VERIFIED, REJECTED, WITHDRAWN }`
- `DoctorLicenceRepository.findLatest(long appUserId): Optional<DoctorLicence>` (newest row that isn't `REPLACED`)
- `MyLicenceService.mine(): MyLicenceResponse`, `send(Syndicate, String number): MyLicenceResponse`
- `MyLicenceResponse(LicenceStatus status, Syndicate syndicate, String number, OffsetDateTime sentAt, OffsetDateTime decidedAt, String reason)`, nulls left out
- `StaffMemberResponse.licenceStatus` (`LicenceStatus`, left out for someone without an active doctor role)

- [ ] **Step 1: Failing tests.** `MyLicenceIT`:
  - `aNewDoctor_hasSentNothing` (`NOT_SENT`, nothing else), `send_waitsForTheOperator` (`PENDING`, number, `sent_at`), `arabicDigits_areStoredAsAscii`.
  - `anotherNumber_replacesTheOneWaiting` (old row `REPLACED`), `theSameNumberAgain_changesNothing` (one row, same `sent_at`, also written `204-417`).
  - `aVerifiedLicence_cantBeChanged` (409 `LICENCE_VERIFIED`), `afterARejection_orAWithdrawal_theyCanSendAgain`.
  - `aNationalIdAsTheNumber_isRefused_andWrittenNowhere`: 14 digits plain, spaced, dashed and in Arabic digits; 400 `VALIDATION_ERROR` on `number`; no row; neither the answer nor the captured log holds the digits.
  - `twoSendsAtOnce_leaveOneWaiting`; `theSixthInAnHour_is429`; `nurseReceptionAndAPlainAdministrator_are403`; `anOwnerWhoIsADoctor_canSendWhileTheClinicIsInReview`; `aRevokedDoctor_is403` (`DOCTOR_GRANT_REQUIRED`); `theAnswer_isNoStore`.
  - `StaffMemberIT.theAdministrator_seesTheStateButNeverTheNumberOrReason`.
- [ ] **Step 2: Run** `-Dit.test=MyLicenceIT,StaffMemberIT`. Expected: FAIL, 404 on `/api/v1/me/licence`.
- [ ] **Step 3: Implement.** `send`: limiter, then the caller's active doctor grant, then `users.lockById` so that one login's sends take turns, then the open row locked `FOR UPDATE`. An operator's decision on the same row therefore comes wholly before or after.
- [ ] **Step 4: Regenerate the contract, run** the tests above, `AuthorizationCoverageTest`, `PendingClinicSetupTest`, `PendingClinicGateIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): a doctor sends their syndicate number (API)`

### Task 3: The gate

**Files:**
- Create: `licence/DoctorGate.java`
- Modify: `visit/VisitService.java` (`currentDoctor`), `review/VisitDisputeService.java` (`answeringAs`), `portal/PortalAccessService.java` (`giveLink`), `patient/PatientLinkService.java` (`lockAsDoctor`)
- Test: `web/DoctorGateIT.java`

**Interfaces — produces:**
- `DoctorGate.requireVerified(long appUserId): void` throws `DOCTOR_NOT_VERIFIED`; `isVerified(long appUserId): boolean`
- The grant check stays first: a revoked doctor still gets `DOCTOR_GRANT_REQUIRED`.

- [ ] **Step 1: Failing tests** in `DoctorGateIT`, each for `NOT_SENT`, `PENDING`, `REJECTED` and `WITHDRAWN`, asserting 403 `DOCTOR_NOT_VERIFIED` and that nothing was written, the access log included:
  - `recording`, `correcting`, `answeringAReport`, `givingAPortalLink`, `linkingAFile`, `unlinkingAFile`.
  - `readingStaysOpen`: file, visits, search, registering a patient, opening a file without an ID.
  - `onceVerified_theSameSessionWrites`, `aWithdrawal_stopsTheSameSession` (same token both times).
  - `anUncheckedDoctorWhoIsAlsoAnAdministrator_answersAsAdministrator` (`responded_as` is `ADMIN`); once verified, `DOCTOR`.
  - `visitsRecordedBefore_stayAfterAWithdrawal`, for the clinic and in the portal.
  - `aDoctorAtTwoClinics_isCheckedAtEach`; `aDoctorInvitedAgain_isStillVerified`.
- [ ] **Step 2: Run** `-Dit.test=DoctorGateIT`. Expected: FAIL, 201 where 403 is expected.
- [ ] **Step 3: Implement** the four calls. In `answeringAs`: a verified doctor answers as `DOCTOR`; otherwise an administrator as `ADMIN`; otherwise `DOCTOR_NOT_VERIFIED` when the doctor grant is active, else `DOCTOR_GRANT_REQUIRED`.
- [ ] **Step 4: Run** `DoctorGateIT` and every IT that records visits or gives links: `Visit*IT,Patient*IT,Portal*IT,ClinicReportIT,FormerStaffIT,InviteIT`. Expected: PASS, with changes to those tests only where they build a doctor by raw SQL.
- [ ] **Step 5: Commit** `feat(licence): only a checked doctor records visits`

### Task 4: The operator's side

**Files:**
- Create: `licence/DoctorReviewService.java`, `web/PlatformDoctorController.java`, `web/dto/DoctorReviewPage.java`, `web/dto/DoctorReviewDetail.java`, `web/dto/VerifyDoctorRequest.java`, `web/dto/LicenceReasonRequest.java`, `licence/DoctorCheck.java`
- Test: `web/PlatformDoctorIT.java`, `AuthorizationCoverageTest`

**Interfaces — produces:**
- `enum DoctorCheck { REGISTER, CARD }`; the audit reason of a verification is `checks:REGISTER,CARD`
- `GET /platform/doctors?status=&cursor=`: `status` is `PENDING` (default), `VERIFIED`, `REJECTED` or `WITHDRAWN`. Answer: `DoctorReviewPage(List<Item> items, long waiting, String nextCursor)`; `Item(long id, String fullName, long clinicId, String clinicName, String specialty, Syndicate syndicate, String number, OffsetDateTime sentAt)`. Ordered and paged by `sent_at` then `id` with `KeysetCursor`, 50 a page.
- `GET /platform/doctors/{id}`: `DoctorReviewDetail(long id, LicenceState state, String fullName, String email, String specialty, Clinic clinic, Syndicate syndicate, String number, OffsetDateTime sentAt, OffsetDateTime decidedAt, String reason, List<SameNumber> sameNumber, List<HistoryEntry> history)`; `Clinic(long id, String name, String phone, String status)`; `SameNumber(long id, String fullName, String clinicName, LicenceStatus status)`, at most 20; `HistoryEntry(String action, OffsetDateTime at, String number, String reason)`, newest first, `action` is `SENT` or the audit action.
- `POST …/verify`, `/reject`, `/withdraw` answer 200 with the detail.

- [ ] **Step 1: Failing tests** in `PlatformDoctorIT`:
  - `waiting_isOldestFirst_theOthersNewestFirst`, `fiftyAtATime_withACursor` (no row twice or missing), `theWaitingNumber_countsWhatTheTabShows`.
  - `aLoginSentAgainAfterARejection_isOnlyInWaiting`; `leftOrInvitedOrInARejectedOrSuspendedClinic_isNotListed`; `aClinicInReview_isListed`.
  - `verify_needsBothChecks` (none, one, one twice: 400 `LICENCE_CHECKS_REQUIRED`, still `PENDING`; unknown: 400), `verify_opensTheGate_andIsRecorded` (one audit row with the operator, the request and `checks:REGISTER,CARD`).
  - `reject_andWithdraw_needAReason_andTheDoctorReadsIt`; `withdraw_worksOnlyOnAVerifiedOne` (409 `LICENCE_CHANGED`).
  - `aReplacedRequest_cantBeDecided` (409 `LICENCE_CHANGED`); `twoOperatorsAtOnce_oneDecides`; `aNumberChangedDuringTheDecision_isNeverVerified` (concurrent, repeated).
  - `theSameNumberElsewhere_isShown`: other spelling, another clinic, another name; not for another syndicate; never the doctor's own older requests.
  - `someoneWhoLeft_canStillBeWithdrawnByAddress`; `anUnknownRequest_is404`; `staffAndPatients_areRefused`; `theAnswers_areNoStore`; `aClinicsHistory_leavesTheseDecisionsOut`.
- [ ] **Step 2: Run** `-Dit.test=PlatformDoctorIT`. Expected: FAIL, 404.
- [ ] **Step 3: Implement.** Each decision is one conditional update, `WHERE id = ? AND state = ?`; 0 rows is `LICENCE_CHANGED`, or `LICENCE_NOT_FOUND` when no such row exists. The audit row is in the same transaction. The list takes each login's newest request that isn't `REPLACED`, then filters by state. For `PENDING` the cursor's comparison is turned round, and its first page starts from the lowest position, not `KeysetCursor.START`.
- [ ] **Step 4: Regenerate the contract, run** the tests above and `PlatformFacilityDetailIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): the operator checks a doctor (API)`

### Task 5: The staff pages

**Files:**
- Create: `frontend/src/api/licence.ts`, `frontend/src/screens/staff/LicencePanel.tsx`
- Modify: `state/staffSession.tsx`, `screens/staff/MyAccount.tsx`, `StaffLayout.tsx`, `StaffMemberPage.tsx`, `api/clinicAdmin.ts`, `screens/patients/VisitsPanel.tsx`, `PortalAccessPanel.tsx`, `PatientFile.tsx`, `visitShared.ts` and the error maps of the reply, link and give-link dialogs, `i18n/messages.ts`
- Test: `screens/staff/licence.test.tsx`, `visits.test.tsx`, `portalAccess.test.tsx`, `linkFiles.test.tsx`, `staff-member.test.tsx`

**Interfaces — produces:**
- `licenceApi.mine(): Promise<MyLicence>`, `licenceApi.send(syndicate, number): Promise<MyLicence>`; `MyLicence { status, syndicate, number, sentAt, decidedAt, reason }`
- `useStaffSession()` gains `licence: LicenceStatus | null` (null: not a doctor, or not known), `doctorBlocked: boolean` (known, and not `VERIFIED`), `refreshLicence(): Promise<void>`, `licenceIs(status): void`

- [ ] **Step 1: Failing tests**, each in `ar` and `en` where words show:
  - `licence.test.tsx`: each state on My account; an empty, too short and 14-digit number is refused in the form without a request; "Change the number" opens the form filled; after sending, the panel waits and the strip changes without a reload; the panel isn't there for a nurse; an owner of a clinic in review has it.
  - The strip: its four texts, gone when verified; read again on each page change until verified; no strip and all buttons when the read fails.
  - `visits.test.tsx`: a blocked doctor sees the visits, one line, and no Record or Correct; `aRefusedSave_keepsTheText`: 403 `DOCTOR_NOT_VERIFIED` shows the spec's sentence, the typed diagnosis and notes stay, and the strip appears.
  - A blocked doctor has no Give link, Link or Undo link, and no Reply unless also an administrator.
  - `staff-member.test.tsx`: the administrator's line in each state, absent for a nurse.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens`. Expected: FAIL, the panel is missing.
- [ ] **Step 3: Implement.** The licence is read beside the clinic's status, before the first screen, only for a doctor. A read that answers after a sign-out or after a later send is dropped, as `readEmailState` does. The line in the visits area: `ماتقدرش تسجّل أو تصحّح زيارات قبل ما ترخيصك يتوثّق.` / `You can't record or correct visits until your licence is verified.`
- [ ] **Step 4: Run** the same command and `npm run typecheck`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): the doctor's side on the staff pages`

### Task 6: The console

**Files:**
- Create: `frontend/src/api/platformDoctors.ts`, `frontend/src/screens/platform/PlatformDoctors.tsx`, `DoctorReview.tsx`, `doctors.test.tsx`
- Modify: `App.tsx` (`/platform/doctors`, `/platform/doctors/:id`), `PlatformLayout.tsx`, `state/platformSession.tsx`, `tags.tsx`, `api/platform.ts` (exports its `auth`), `i18n/messages.ts`

**Interfaces — produces:**
- `platformDoctorsApi.list(status, cursor?)`, `.doctor(id)`, `.verify(id)`, `.reject(id, reason)`, `.withdraw(id, reason)`
- `usePlatformSession()` gains `doctorsWaiting: number | null` and `refreshDoctorsWaiting()`; the nav shows the number as Reports does for clinics

- [ ] **Step 1: Failing tests:** the four tabs and their empty lists; "Show more" adds the next page; the count in the nav; Verify stays disabled until both ticks; the syndicate's search opens `https://www.ems.org.eg/services/inquiry?type=specialties` in a new tab with `noopener noreferrer`, and only for `DOCTORS`; Copy copies the number; the same-number warning, one line per login; Reject and Withdraw need a reason and say the doctor reads it; `LICENCE_CHANGED` shows its sentence, loads again and clears the ticks; history in words, never raw codes; an unknown id says so; a 401 signs out.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/platform`. Expected: FAIL, no such page.
- [ ] **Step 3: Implement**, with the clinic list's and review page's parts and classes.
- [ ] **Step 4: Run** the same command and `npm run typecheck`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(licence): the operator's Doctors page`

### Task 7: Documents and the whole check

- [ ] **Step 1: Documents.** `deploy/server/README.md`: "Checking doctors" (what each tick means, delete the photo of the card afterwards) and "Releasing the licence check" (the spec's steps for release day). `README.md`: the new pages and `/staff/account`. Roadmap: decision D27, A10 done, Unknown #6 closed. `PORT-CHECKLIST.md`: rows STF-R13 to R23 and the ten endpoints, each ported, changed or dropped with the reason. `docs/LATER.md`: an email to the operator about a new request; the specialty beside the name and email that can't be corrected; the old `CredentialCleanupService` only clears expired sign-in rows, so it stays with "Purge job for expired tokens".
- [ ] **Step 2: Whole suites.** `mvn -q verify`, then `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: all green, no skipped test.
- [ ] **Step 3: In a browser,** ar and en, 390 and 1280 px: send, verify, record a visit, withdraw while a visit is being typed, refused with the text kept, send again. Look at each screenshot for direction, overflow and mixed text.
- [ ] **Step 4: Commit** `docs: the doctor licence check`
- [ ] **Step 5: Fresh review** of the whole branch by a new reviewer agent on the most capable model available, with this plan's Review Focus. Critical and Important findings are fixed test-first, then Step 2 again.
- [ ] **Step 6: Push once and open a draft pull request** with the "Fresh review" section and why the contract changed.
