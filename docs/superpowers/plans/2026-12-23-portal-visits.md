# Portal visits, and the doctor's handover (A7, PR 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A doctor, not the desk, gives the patient their portal link, and the signed-in patient reads their own visits from every linked clinic.

**Architecture:** The one desk action splits in two: the desk's card check (no link in the answer) and the doctor's setup link, allowed while this clinic's newest check matched and is under 24 hours old. Portal visits are read by one native query that starts from the account's active links, never through the tenant filter, and are nested by the staff history's own code. `V13` adds the patient actor to `access_log` and ends access given the old way.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, Testcontainers, MockMvc; React + TypeScript + Vite + Vitest, `qrcode` (already a dependency). No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-19-portal-design.md` (this plan is its "PR 2").

## Global Constraints

- No national ID in any column, log, URL, response or `toString`.
- Another clinic's patient, and a visit that isn't the patient's to see, answer 404, never 403.
- Every endpoint is named in `AuthorizationCoverageTest`; `@PreAuthorize` on both controller and service.
- Flyway migrations are never edited once merged. New one here: `V13__portal_visits.sql`.
- The setup link: 72 hours, single use, only the SHA-256 stored, returned once with `Cache-Control: no-store`, never logged, never in an answer to someone who isn't a doctor.
- A card check is good for 24 hours, at the clinic that made it, while it is that clinic's newest check of the person and matched.
- The portal is read-only. Its only writes are audit rows, in the read's own transaction.
- Screen copy in both `ar` and `en`; dates in Cairo time with Western digits; names and clinical text in their own `<bdi>`; CSP `'self'` only.
- After each task that changes an endpoint, regenerate the contract: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. A card that matched in the morning, then a **mistyped number** at the same desk: the doctor is refused until the card matches again. Test in Task 2.
2. A doctor's page left open until the **check runs out**: the click says the card needs checking again and the panel catches up; no link. Tests in Tasks 2 and 3.
3. A patient with files at **two clinics, only one linked**: nothing of the other clinic shows, its visit's id is a 404, and no audit row lands there. Test in Task 5.
4. A clinic **removes access while the patient is reading**: the next list lacks that clinic and the open visit answers 404, with the session still signed in. Test in Task 5.
5. A visit with **notes and no diagnosis**, and a **correction whose visit was voided**: the row still says something useful, and the correction stands alone with its reason. Tests in Tasks 5 and 6.

---

### Task 1: `V13`: patient audit rows, and an end to old access

**Files:**
- Create: `src/main/resources/db/migration/V13__portal_visits.sql`
- Test: `src/test/java/com/carepath/migration/V13PortalVisitsIT.java`

**Interfaces:**
- Produces: `access_log.patient_account_id BIGINT NULL` (no foreign key, like the table's other ids); `ck_access_log_patient_account` = `(actor_type = 'PATIENT') = (patient_account_id IS NOT NULL)`.

- [ ] **Step 1: Write the failing tests**
  - `patientRow_needsAnAccount_andStaffRowMustNotCarryOne`: a PATIENT row without an account and a STAFF row with one both throw `DataIntegrityViolationException` naming `ck_access_log_patient_account`; the two right shapes insert.
  - `accessGivenBeforeV13_isEnded_andAccountsStay`: in a new database on the test container (`CREATE DATABASE`), run Flyway to target 12; insert one ACTIVE account with an active link, one unused token, one used token and one link already ended with reason `moved`; migrate to 13. Then: no active link; the ended link has `unlinked_at`, `unlinked_by_staff_role_id` NULL and reason `Links are now given by a doctor`; the older one still reads `moved`; the unused token has `superseded_at`, the used one doesn't; the account is still ACTIVE with its email and password hash.
- [ ] **Step 2: Run it.** `-Dit.test=V13PortalVisitsIT`. Expected: FAIL, no column `patient_account_id`.
- [ ] **Step 3: Write the migration**: the column, the CHECK, one UPDATE on `patient_setup_token` (open rows) and one on `patient_account_link` (active rows). A header comment says why access is ended.
- [ ] **Step 4: Run it again, with `V12PatientPortalIT`, `V7PatientsAccessLogIT` and `AppRoleGrantsIT`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): V13, patient audit rows, and access given by a desk ends`

### Task 2: The desk checks, the doctor gives the link (API)

**Files:**
- Modify: `portal/PortalAccessService.java`, `web/PortalAccessController.java`, `web/dto/PortalAccessResponse.java`, `service/IdentityVerificationService.java`, `repository/IdentityVerificationRepository.java`, `service/DomainError.java` (all under `src/main/java/com/carepath/`)
- Rename: `web/dto/GivePortalAccessRequest.java` → `CardCheckRequest.java`; `GivePortalAccessResponse.java` → `SetupLinkResponse.java` (same fields, same redacted `toString`)
- Modify tests: `web/PortalFixtures.java`, `web/PortalAccessIT.java`, `web/PortalAuthIT.java`, `web/PortalProfileIT.java`, `security/AuthorizationCoverageTest.java`, `service/IdentityVerificationServiceIT.java`
- Regenerate: `docs/api/contract.txt`

**Interfaces:**
- Produces:
  - `POST /api/v1/patients/{id}/portal-access/card-check` `{national_id}` → `PortalAccessResponse`, `hasAnyRole('RECEPTIONIST','ADMIN')`; `PortalAccessService.checkCard(long patientId, String nationalId)`.
  - `POST /api/v1/patients/{id}/portal-access/setup-link`, no body → `SetupLinkResponse(String setupLink, OffsetDateTime expiresAt)`, no-store, `hasRole('DOCTOR')`; `PortalAccessService.giveLink(long patientId)`, `@AuditPatientAccess(LINK_PATIENT_ACCOUNT)`.
  - `POST /api/v1/patients/{id}/portal-access` is gone.
  - `PortalAccessResponse` gains `OffsetDateTime cardCheckedUntil`, last field, null when no check is good.
  - `IdentityVerificationService.matchedAtClinic(long personId, long facilityId)` → `Optional<OffsetDateTime>`: when this clinic's newest row for the person is VERIFIED, its `created_at`.
  - `DomainError.PORTAL_CARD_CHECK_NEEDED(409, "The patient's ID card must be checked here first")`.
  - `PortalFixtures.checkCard(Member, long, String)`, `giveLink(Member, long)`, and `setupToken(Member desk, Member doctor, long patientId, String nationalId)`.

- [ ] **Step 1: Write the failing tests** in `PortalAccessIT`
  - `checkCard_verifies_andNeverReturnsALink`: 200, `identity_verified` true, `card_checked_until` 24 hours after the check; the body contains neither `setup_link` nor `token=`; no account, no token and no `LINK_PATIENT_ACCOUNT` row.
  - `giveLink_afterTheCheck_returnsTheLinkOnce_andNamesTheDoctor`: no-store, link starts with `<base>/portal/setup#token=`, one open token created by the doctor's grant, one audit row with the doctor's `user_id`.
  - `giveLink_withoutACheck_is409`, `giveLink_whenTheCheckIsOlderThan24Hours_is409` (the row's `created_at` inserted 24 h 1 min ago), `giveLink_at23Hours_works`, `giveLink_afterALaterMismatch_is409_untilTheCardMatchesAgain`, `giveLink_ignoresAnotherClinicsCheck` (both ways: their match doesn't help, their mismatch doesn't block). Each 409 is `PORTAL_CARD_CHECK_NEEDED` and issues nothing.
  - `giveLink_byReceptionANurseOrAnAdmin_is403`, `giveLink_byADoctorRevokedSinceSigningIn_is403` (`DOCTOR_GRANT_REQUIRED`), `giveLink_forAnotherClinicsPatient_is404`, `giveLink_forAPassportPatient_is409` (`PORTAL_NEEDS_NATIONAL_ID`).
  - `anOwnerWhoIsAlsoADoctor_doesBothSteps`; `theOldDeskEndpoint_isGone` (`POST …/portal-access` answers 405 and issues nothing).
  - Move every existing `give_*` test to the step it is about. None is dropped: card failures to `checkCard`; replacing links, two clinics at once, and accounts elsewhere to `giveLink`. `neitherTheCardNorTheLinkIsLogged` covers both calls.
- [ ] **Step 2: Run** `-Dit.test=PortalAccessIT`. Expected: FAIL (404 on the new paths).
- [ ] **Step 3: Implement.** `CARD_CHECK_GOOD_FOR = Duration.ofHours(24)` in `PortalAccessService`. `giveLink` order: patient (404), identifier type, active DOCTOR grant, card check, then the existing insert, lock and issue. `checkCard` keeps the identifier-type check before the card is looked at.
- [ ] **Step 4: Regenerate the contract, and run** `PortalAccessIT,PortalAuthIT,PortalProfileIT,JwtRealmIsolationIT,IdentityVerificationServiceIT` and `-Dtest=AuthorizationCoverageTest,ApiContractTest`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): the desk checks the card, a doctor gives the link`

### Task 3: The same two steps on the patient file

**Files:**
- Modify: `frontend/src/api/portalAccess.ts`, `frontend/src/screens/patients/PortalAccessPanel.tsx`, `frontend/src/lib/dates.ts`, `frontend/src/i18n/messages.ts`
- Rename: `GiveAccessDialog.tsx` → `CheckCardDialog.tsx`; create `GiveLinkDialog.tsx` beside it
- Test: `portalAccess.test.tsx`, `frontend/src/api/portalAccess.test.ts`, `frontend/src/lib/dates.test.ts`

**Interfaces:**
- Produces: `portalAccessApi.checkCard(patientId, nationalId): Promise<PortalAccessStatus>`, `portalAccessApi.giveLink(patientId): Promise<GivenAccess>`, `PortalAccessStatus.cardCheckedUntil: string | null`, `formatDateTime(iso, locale): string` (Cairo time, 24-hour; "26 December 2026 at 14:30").

Copy (English; Arabic beside it in the same informal register as the panel):

| Key (`patients.portal.`) | en | ar |
|---|---|---|
| `checkCard` | Check ID card | راجع بطاقة المريض |
| `cardMatches` | The card matches. The doctor can now give the patient their link. | البطاقة مطابقة. الدكتور يقدر دلوقتي يدّي المريض الرابط. |
| `cardGood` | Card checked. A doctor can give the link until {date}. | البطاقة اتراجعت. الدكتور يقدر يدّي الرابط لحد {date}. |
| `cardNeeded` | To give a link, reception checks the patient's ID card first. | عشان تدّي رابط، الاستقبال لازم يراجع بطاقة المريض الأول. |
| `give` | Give portal link | ادّي المريض رابط البوابة |
| `giveBefore` | Do this with the patient in front of you. A new link cancels the last one. | اعمل ده والمريض قدامك. الرابط الجديد بيلغي اللي قبله. |
| `showLink` | Show the link | اعرض الرابط |
| `scan` | The patient can scan this with their phone's camera. | المريض يقدر يصوّره بكاميرا موبايله. |
| `error.PORTAL_CARD_CHECK_NEEDED` | The card check has run out or didn't match. Ask reception to check the card again. | مراجعة البطاقة انتهت أو ماكانتش مطابقة. اطلب من الاستقبال يراجع البطاقة تاني. |

`linkOnce`, `linkHow`, `linkLabel`, `linkUntil` stay; `newLink` goes. Four patient strings stop sending people to the desk for a link: `portal.login.forgot` ("Forgot your password? Ask your clinic for a new setup link, and bring your ID card." / "نسيت كلمة المرور؟ اطلب رابط تفعيل جديد من عيادتك، وهات بطاقتك معاك."), `portal.setup.dead` and `portal.home.noClinics` ("your clinic" / "عيادتك" for "clinic desk" / "استقبال …"), and the test that quotes them.

- [ ] **Step 1: Write the failing tests**
  - `reception checks the card and never sees a link`: the POST goes to `/card-check`; the dialog says `cardMatches`; the page holds no `token=`; no "Give portal link" button; after Done the panel shows `cardGood`.
  - `a doctor gives the link once`: opening the dialog sends nothing; **Show the link** posts once, even on a double click; the link, the QR canvas (named by `scan`), Copy and the expiry show; Done drops the link from the page.
  - `a doctor without a good check reads what to do`: `cardNeeded`, no button; the same when `card_checked_until` has passed.
  - `a check that ran out while the page was open`: the 409 shows its message, no link, and closing reloads the panel.
  - `an owner who is also the doctor sees both buttons`; `a nurse sees the state and no button`; the same panel in Arabic.
  - Keep the card-refusal table and the remove tests.
- [ ] **Step 2: Run** `npx vitest run src/screens/patients src/api/portalAccess.test.ts src/lib`. Expected: FAIL.
- [ ] **Step 3: Implement.** `GiveLinkDialog` takes over the link view of the old dialog and draws the QR as `InviteLinkPanel` does. Neither dialog keeps the number or the link after closing.
- [ ] **Step 4: Run again, then `npm run typecheck`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): card check and link are two steps on the patient file`

### Task 4: Audit rows for a patient's own reads

**Files:**
- Modify: `domain/AccessLog.java`, `audit/AccessLogWriter.java`, `audit/AuditAction.java`, `audit/AccessLogReader.java`, `repository/AccessLogRepository.java`, `web/dto/AccessLogEntry.java`
- Test: `audit/AccessLogTransactionIT.java`, `web/PatientAccessLogIT.java`

**Interfaces:**
- Produces: `AccessLogWriter.recordPatientAccess(AuditAction action, long patientAccountId, Collection<ClinicFile> files)`, `Propagation.MANDATORY`; `record ClinicFile(long facilityId, long patientId, long personId)` in `com.carepath.audit`; `AuditAction.PORTAL_VIEW_HISTORY`, `PORTAL_VIEW_VISIT`; `AccessLogEntry` gains `String actorType` (`STAFF` or `PATIENT`), second field.

- [ ] **Step 1: Write the failing tests**
  - `aPatientRow_carriesTheAccountAndEachFilesClinic`: two files give two rows, each with its own `facility_id`, `patient_id`, `person_id`, the account, `actor_type = PATIENT`, and NULL `user_id` and `actor_staff_types`. No files, no rows. Outside a transaction it throws.
  - `accessLog_marksThePatientsOwnReads_andShowsOnlyThisClinics`: a PATIENT row here reads `actor_type: "PATIENT"` with no `actor_name`; staff rows read `STAFF`; the row at another clinic isn't listed.
- [ ] **Step 2: Run** `-Dit.test=AccessLogTransactionIT,PatientAccessLogIT`. Expected: FAIL to compile.
- [ ] **Step 3: Implement**, and regenerate the contract.
- [ ] **Step 4: Run again, with `-Dtest=ActorStaffTypesIsDisplayOnlyTest,ApiContractTest`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(audit): a patient's own reads are logged as the patient's`

### Task 5: Portal visits (API)

**Files:**
- Create: `portal/PortalVisitService.java`, `portal/PortalVisitRow.java`, `repository/PortalVisitRepository.java`, `web/dto/PortalVisitResponse.java`, `web/dto/PortalCorrection.java`
- Modify: `web/PortalController.java`, `visit/VisitNesting.java` (generic and public), `visit/VisitService.java` (its caller), `repository/PatientAccountLinkRepository.java`
- Test: `web/PortalVisitsIT.java` (new), `visit/VisitNestingTest.java`, `security/AuthorizationCoverageTest.java`, `web/JwtRealmIsolationIT.java`

**Interfaces:**
- Consumes: `recordPatientAccess`, `ClinicFile` (Task 4); the fixtures of Task 2.
- Produces:
  - `VisitNesting.nest(List<T> newestFirst, Shape<T> shape, BiFunction<T, List<T>, R> view)` → `List<R>`; `record Shape<T>(Function<T, Long> id, Function<T, Long> amends, Function<T, OffsetDateTime> createdAt)`.
  - `PortalVisitRepository extends Repository<PatientAccountLink, Long>`, `List<PortalVisitRow> findVisible(long accountId)`.
  - `GET /api/v1/portal/visits` → `List<PortalVisitResponse>`; `GET /api/v1/portal/visits/{id}` → `PortalVisitResponse`; both `hasRole('PATIENT')`, account from the token.
  - `PortalVisitResponse(long id, String clinic, String doctorName, String doctorSpecialty, String departmentName, OffsetDateTime visitDatetime, String diagnosis, boolean hasNotes, String notes, String correctionReason, OffsetDateTime createdAt, List<PortalCorrection> corrections)`; `PortalCorrection(long id, String doctorName, String doctorSpecialty, String diagnosis, boolean hasNotes, String notes, String reason, OffsetDateTime createdAt)`. In the list, `notes` is always null, on both. `toString` shows only the id. No doctor id, patient id or voided flag.

The query is the scope, so it is fixed here:

```sql
SELECT v.id, v.facility_id, v.patient_id, p.person_id, f.name, u.full_name, v.doctor_specialty_snapshot,
       d.name, v.visit_datetime, v.diagnosis, v.notes, v.amends_visit_id, v.amendment_reason, v.created_at
FROM patient_account_link l
JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
JOIN visit v ON v.patient_id = p.id AND v.facility_id = p.facility_id
JOIN facility f ON f.id = v.facility_id
JOIN app_user u ON u.id = v.doctor_id
LEFT JOIN department d ON d.id = v.department_id
WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL AND v.patient_visible
  AND NOT EXISTS (SELECT 1 FROM voided_visit w WHERE w.visit_id = v.id)
ORDER BY v.visit_datetime DESC, v.id DESC
```

- [ ] **Step 1: Write the failing tests** in `PortalVisitsIT`
  - `visits_comeFromEveryLinkedClinic_newestFirst`: clinic, doctor and specialty names; `has_notes` true and no `notes` field.
  - `corrections_nestUnderTheirVisit_withTheReason`; `aCorrectionOfAVoidedVisit_standsAlone_withItsReason`.
  - `voidedAndHiddenVisits_areLeftOut_andAre404ById`, a hidden visit's correction too.
  - `aClinicThatIsNotLinked_showsNothing_andGetsNoAuditRow`: same person, second file; the list lacks it; its visit id is 404 `VISIT_NOT_FOUND`; no PATIENT row there.
  - `whenAClinicRemovesAccess_theNextReadLacksIt`: list and detail (404), while `/portal/me` still answers 200.
  - `aSuspendedClinicsVisits_stay`; `withNoClinicLinked_theListIsEmpty_not403`.
  - `aVisit_showsNotesDepartmentAndFullCorrections`; `aNestedCorrectionsId_is404`; `anotherPatientsVisit_is404`.
  - `readingTheList_writesOneRowPerLinkedFile`, an empty file included; `readingAVisit_writesOneRowAtItsClinic`; a 404 writes none.
  - `aVisitWithoutADiagnosis_hasNotes`.
  - In `JwtRealmIsolationIT`: staff and platform tokens get 401 on both paths.
- [ ] **Step 2: Run** `-Dit.test=PortalVisitsIT`. Expected: FAIL (404 on the paths).
- [ ] **Step 3: Make `VisitNesting` generic** and move its test and `VisitService` to the new signature. Run `-Dtest=VisitNestingTest` and `-Dit.test=VisitHistoryIT`. Expected: PASS, with the assertions unchanged.
- [ ] **Step 4: Implement the rest.** The detail nests the same list and picks the top-level row with that id, so the two can't disagree. Both methods are `@Transactional`, not read-only, because of the audit rows. The list's audit files come from the active links (add a query returning facility, patient and person), not from the visits found.
- [ ] **Step 5: Regenerate the contract, and run** `PortalVisitsIT,JwtRealmIsolationIT,VisitHistoryIT` and `-Dtest=AuthorizationCoverageTest,ApiContractTest,TenantArchitectureTest`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(portal): a patient reads their own visits`

### Task 6: The patient's visit pages

**Files:**
- Create: `frontend/src/screens/portal/PortalVisits.tsx` (the list, used by the home), `frontend/src/screens/portal/PortalVisitPage.tsx`, `frontend/src/screens/portal/visits.test.tsx`
- Modify: `frontend/src/api/portal.ts`, `frontend/src/state/portalSession.tsx`, `frontend/src/screens/portal/PortalHome.tsx`, `frontend/src/App.tsx`, `frontend/src/i18n/messages.ts`, `frontend/src/styles/admin.css`
- Test: `frontend/src/api/portal.test.ts`

**Interfaces:**
- Consumes: the endpoints of Task 5, `formatDateTime` (Task 3).
- Produces: `portalApi.visits(): Promise<PortalVisit[]>`, `portalApi.visit(id: number): Promise<PortalVisit>`; `usePortalSession().guard<T>(call: () => Promise<T>): Promise<T>`, which signs the patient out on a 401 no refresh could fix, then rethrows (`loadProfile` uses it too); the route `/portal/visits/:id` inside `PortalLayout`.

Copy: `portal.visits.empty` "No visits to show yet." / "لسه مفيش زيارات تتعرض."; `portal.visits.notesOnly` "Open the visit to read the doctor's notes." / "افتح الزيارة عشان تقرا ملاحظات الدكتور."; `portal.visits.open` "Open the visit" / "افتح الزيارة"; `portal.visits.back` "Back to your visits" / "ارجع لزياراتك"; `portal.visits.missing` "This visit isn't available." / "الزيارة دي مش متاحة."; `portal.visits.department` "Department" / "القسم". "Diagnosis", "Notes", "Correction" and "Reason for the correction" reuse the `patients.visits.*` strings. `portal.home.visitsSoon` goes.

- [ ] **Step 1: Write the failing tests**
  - `lists visits with date, clinic, doctor, specialty and diagnosis`; each row is a link to `/portal/visits/<id>`; no notes on the page.
  - `shows a correction under its visit with its reason`; `a correction on its own is marked`; `a visit with notes only says so`.
  - `opens a visit and shows notes, department and corrections`; Back returns to the list.
  - `a visit that isn't available says so` for a 404 and for `/portal/visits/abc`, which sends no request.
  - `a failed load offers a retry`; `a session ended elsewhere returns to the sign-in`; `the clinics still show when the visits fail`.
  - `a visit time is shown in Cairo time`: `2026-12-20T22:30:00Z` reads "21 December 2026 at 00:30".
  - The list and the detail in Arabic, an English diagnosis in its own `<bdi>`.
- [ ] **Step 2: Run** `npx vitest run src/screens/portal src/api/portal.test.ts`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run again, then the whole frontend command from `CLAUDE.md`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): the visit list and the visit page`

### Task 7: Documents

**Files:** `docs/port/PORT-CHECKLIST.md`, `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md`, `docs/LATER.md` if it names the desk link

- [ ] **Step 1:** Tick `GET /portal/visits`, `GET /portal/visits/{id}`, POR-R9, POR-R10, POR-R11 and AUD-R6 with their tests' names, and update the `link-account` and POR-R4 rows to the two steps. In the roadmap: D19 now says the doctor gives the link after the desk's card check (the owner's choice, 2026-12-23), and the A7 row says PR 2 is done.
- [ ] **Step 2: Commit** `docs(portal): the handover and the visits in the checklist and roadmap`

## After the last task

- `mvn -q verify` and the whole frontend command from `CLAUDE.md`. Expected: PASS.
- Look at the panel, both dialogs, the visit list and the visit page in a browser, in `ar` and `en`, at 1280 and 390 px.
- Draft PR. Its description says that releasing it **ends every portal access given so far**, and that desk pages left open need a reload.
- Fresh review by a new reviewer agent; fix Critical and Important findings test-first; fill in the "Fresh review" section.
