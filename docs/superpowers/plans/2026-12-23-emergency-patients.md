# Emergency patients (files without an ID) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Doctors and nurses open a file for someone with no ID, the clinic adds the ID later, and if the person already has a file here a doctor links the two.

**Architecture:** One migration and no new table. A file without an ID is a `patient` row with `identifier_type = 'NONE'` and no person; adding the ID fills both in. A link is one column, `main_patient_id`, on the file without an ID. One small component, `PatientFiles`, answers "which files belong to this patient" and "who is behind this file", and every staff-side reader uses it; the two portal queries follow the same column in SQL.

**Tech Stack:** Java 21, Spring Boot 3.5, Spring Data JPA, Flyway, Postgres 16, Testcontainers, MockMvc; React + TypeScript + Vite + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-23-emergency-patients-design.md`

## Global Constraints

- No national ID in any column, log, URL, response or `toString`; a typed name, description or passport in no `toString` or log either.
- `visit` rows are never moved, copied or changed.
- Another clinic's file answers 404 `PATIENT_NOT_FOUND`, never 403, also as the main file of a link.
- Every endpoint has `@PreAuthorize` on the controller and is named in `AuthorizationCoverageTest`.
- Request bodies are records with `@Valid` and size limits.
- The only new migration is `V16__patients_without_id.sql`. Merged ones are never edited.
- Opening, adding an ID, linking and undoing take the clinic's `patient_file_counter` row lock before they read a patient.
- Audit rows are written in the action's own transaction, so an audited read is never `readOnly`.
- Screen copy in both `ar` (Egyptian dialect) and `en`; typed text and names each in their own `<bdi>`; CSP `'self'` only.
- After a task that changes an endpoint: `mvn -q -B -Dtest=ApiContractTest -Dcontract.update=true test`.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **Someone types an ID number or a mobile into the description or the name:** refused, and nothing is stored. Test in Task 1.
2. **Two people act at once:** the same ID added to two files, or added while the desk registers that person: one succeeds, the other is told which file exists. Test in Task 2.
3. **A nurse saves an edit from a page opened before the ID was added:** the ID, person and birth date stay, and so does the edit. Test in Task 2.
4. **A wrong link is undone after the patient read or reported the visit:** the visit is gone from their portal, still in its own file, and its report still opens under Reports. Test in Task 4.
5. **The doctor on duty was the emergency patient:** once linked to their file, they can't correct the visit, answer its report or withdraw it. Test in Task 3.

---

### Task 1: Open a file without an ID, and the waiting list (API)

**Files:**
- Create: `src/main/resources/db/migration/V16__patients_without_id.sql`, `patient/WaitingPatientService.java`, `web/WaitingPatientController.java`, `web/dto/{OpenWithoutIdRequest,WaitingPatient,WaitingPatientPage,NoLongNumber}.java`
- Modify: `patient/{Patient,PatientService,PatientInput}.java`, `repository/PatientRepository.java`, `audit/AccessLogWriter.java`, `portal/PortalAccessService.java`, `web/dto/{PatientResponse,PatientSummary,RegisterPatientRequest,UpdatePatientRequest}.java`, `docs/api/contract.txt` (generated)
- Test: `src/test/java/com/carepath/migration/V16PatientsWithoutIdIT.java`, `web/PatientWithoutIdIT.java`, `web/dto/PatientDtoToStringTest.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Produces:
  - `V16`, on `patient`: `person_id`, `full_name`, `normalized_full_name` and `phone` become nullable; new `description VARCHAR(200)` and `main_patient_id BIGINT`; `ck_patient_identifier_type` also allows `'NONE'`. New constraints and indexes:

    ```sql
    CONSTRAINT ck_patient_person CHECK ((identifier_type = 'NONE') = (person_id IS NULL)),
    CONSTRAINT ck_patient_name_key CHECK ((full_name IS NULL) = (normalized_full_name IS NULL)),
    CONSTRAINT ck_patient_with_id CHECK (identifier_type = 'NONE'
        OR (full_name IS NOT NULL AND phone IS NOT NULL AND description IS NULL AND main_patient_id IS NULL)),
    CONSTRAINT ux_patient_facility_id UNIQUE (facility_id, id),
    CONSTRAINT fk_patient_main FOREIGN KEY (facility_id, main_patient_id) REFERENCES patient (facility_id, id)

    CREATE INDEX ix_patient_waiting ON patient (facility_id, created_at DESC, id DESC)
        WHERE identifier_type = 'NONE' AND main_patient_id IS NULL;
    CREATE INDEX ix_patient_main ON patient (main_patient_id) WHERE main_patient_id IS NOT NULL;
    ```
  - `Patient.NONE = "NONE"`, `Patient.withoutId(Long fileNo, String gender, String description)`, `boolean isWithoutId()`, `getDescription()`, `getMainPatientId()`. The class gets `@DynamicUpdate`, so an edit writes only what it changed.
  - `POST /api/v1/patients/without-id` (DOCTOR, NURSE), body `OpenWithoutIdRequest(String fullName, String phone, String gender, String description, boolean acknowledgeDuplicateWarning)`, answers 201 `PatientResponse` with `Location`. All fields optional: name 2 to 200, mobile as in `RegisterPatientRequest`, gender `M|F`, description up to 200.
  - `GET /api/v1/patients/without-id?cursor=&size=` (DOCTOR, NURSE, RECEPTIONIST) → `WaitingPatientPage(List<WaitingPatient> items, long total, String nextCursor)`; `WaitingPatient(Long id, Long fileNo, String fullName, String gender, String description, OffsetDateTime createdAt)`. Newest first, 10 long, at most 100, `KeysetCursor`; a bad cursor or size is 400 `INVALID_PAGINATION`.
  - `PatientResponse` gains `description` (after `bloodType`); `PatientSummary` gains `identifierType` (last). `full_name` and `phone` are left out when unknown.
  - `UpdatePatientRequest` gains `gender` (`|M|F`) and `description` (up to 200, blank clears). On a file with an ID, either one is `IMMUTABLE_FIELD`.
  - `PatientInput.holdsLongNumber(String)`: ten or more digits in any script. `PatientService.search` uses it in place of its private copy, and a new constraint `@NoLongNumber` uses it on `fullName` in `RegisterPatientRequest`, on `fullName` and `description` in `UpdatePatientRequest` and `OpenWithoutIdRequest`, and in Task 2 on `AddIdentityRequest.fullName`.

- [ ] **Step 1: Write the failing tests.** `V16PatientsWithoutIdIT`: a `NONE` row with a person, a `PASSPORT` row without a person, name, mobile or with a description or main file, and a main file of another clinic are each refused by the database; a bare `NONE` row is accepted. `PatientWithoutIdIT`:
  - `aNurseOpensAFile_withNothingKnown`: body `{}` → 201, `identifier_type: "NONE"`, the clinic's next `file_no`, no `full_name`, `phone`, `birth_date` or `description`; no `person` row is added; one `REGISTER_PATIENT` row with a null person.
  - `everythingTyped_isKept`: "Mona Ali", 01001234567, F, "blue jacket"; Arabic digits in the mobile arrive as ASCII.
  - `aDoctorRecordsAVisit_straightAway`, and reads it back.
  - `receptionAndAdmin_cannotOpen`: 403. Reception reads the list; an administrator gets 403.
  - `aLongNumberInNameOrDescription_is400` (`VALIDATION_ERROR` on that field): `"29001011234567"`, `"٠١٠٠١٢٣٤٥٦٧"`, `"id 2900-1011-234567"`, on opening and on PATCH, and in the name when registering; nothing stored. `"about 40, room 12"` passes.
  - `aNameAndMobileThatMatch_warnFirst`: 409 `POSSIBLE_DUPLICATE` with the candidate, one `SEARCH_RESULT_SHOWN` row; with the tick 201. A name alone never warns, and neither does `{}` twice.
  - `theList_showsOnlyFilesWithoutAnId_newestFirst`: with `total`; one `SEARCH_RESULT_SHOWN` row per file shown; another clinic's files are absent.
  - `pages_neitherRepeatNorSkip_whenAFileArrivesBetween`, `aBadCursorOrSize_is400`.
  - `aFileNumberFindsIt`, and a name with a mobile finds a named one; the item has `identifier_type: "NONE"`.
  - `theDetails_canBeFilledIn`: PATCH name, mobile, sex and description; on a file with an ID, `gender` or `description` is 400 `IMMUTABLE_FIELD`.
  - `thePortalPanel_saysNone`: `GET …/portal-access` is 200 with `identity_verified: false`, `access: "NONE"`; card check and setup link are 409 `PORTAL_NEEDS_NATIONAL_ID`.
- [ ] **Step 2: Run** `-Dit.test=V16PatientsWithoutIdIT+PatientWithoutIdIT`. Expected: FAIL (constraint `person_id` not null; 404 or 405 on the new route).
- [ ] **Step 3: Write the migration and the entity.** `person_id`, `identifier_type`, `passport_number`, `birth_date`, `gender` and `birth_governorate` lose `updatable = false`; `file_no` keeps it.
- [ ] **Step 4: Write the service and controller.** `WaitingPatientService.open` takes `fileNumbers.next` first and uses the duplicate check of `register`, which becomes package-private `requireNoSoftDuplicate(String normalizedName, String phone, LocalDate birthDate, Long except, boolean acknowledged, LocalDate today)`; it runs only when name and mobile are both given. The controller calls `recordShown` on a refusal, as `register` does.
- [ ] **Step 5: Let a file have no person.** `AccessLogWriter` tells "not at this clinic" (throws) from "no person" (null in the row). `PortalAccessService.view` answers "not verified, no access" without asking about a person. Correct the comment in `VisitService` that says every patient is an adult.
- [ ] **Step 6: Name both endpoints in `AuthorizationCoverageTest`, regenerate the contract, and run** `V16PatientsWithoutIdIT,PatientWithoutIdIT,PatientRegisterIT,PatientFindIT,PatientUpdateIT,PatientAccessLogIT,PortalAccessIT,AppRoleGrantsIT`, then the unit tests. Expected: PASS.
- [ ] **Step 7: Commit** `feat(patients): a file can be opened without an ID`

### Task 2: Add the ID (API)

**Files:**
- Create: `patient/PatientIdentities.java`, `web/dto/AddIdentityRequest.java`
- Modify: `patient/{Patient,PatientService,WaitingPatientService,PatientFileNumbers}.java`, `web/WaitingPatientController.java`, `service/DomainError.java`, `audit/AuditAction.java`, `docs/api/contract.txt` (generated)
- Test: `web/PatientAddIdentityIT.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `Patient.isWithoutId()`, `requireNoSoftDuplicate(…, except, …)`.
- Produces:
  - `POST /api/v1/patients/{id}/identity` (DOCTOR, NURSE, RECEPTIONIST), body `AddIdentityRequest(String identifierType, String nationalId, String passportNumber, String fullName, String phone, Boolean adultAttested, boolean acknowledgeDuplicateWarning)` with the validation of `RegisterPatientRequest` (name and mobile required), answers 200 `PatientResponse`.
  - `PatientIdentities`, used by `register` too, so both follow one set of rules: `Checked check(String identifierType, String nationalId, String passportNumber, Boolean adultAttested, LocalDate today)` (format, age, attestation) and `long claim(Checked id, String fullName, String phone, LocalDate today)` (the person's id; throws `DuplicatePatientException.exists`).
  - `PatientFileNumbers.lock(long facilityId)`: `SELECT … FOR UPDATE` on the counter row, no new number.
  - `Patient.identify(…)`: sets the identifier, person, name and mobile, clears the description. A national ID sets birth date, sex and governorate; with a passport the typed sex stays.
  - `DomainError.PATIENT_HAS_ID` (409, "This file already has an ID"); `AuditAction.PATIENT_ID_ADDED`.

- [ ] **Step 1: Write the failing tests** in `PatientAddIdentityIT`:
  - `aNationalId_makesItANormalFile`: same `id` and `file_no`; birth date, sex and governorate from the ID; no description; it leaves the waiting list; its visit is still there; lookup by that ID finds it; one `PATIENT_ID_ADDED` row with the person.
  - `aPassport_makesItANormalFile`: needs `adult_attested`; the sex typed before stays.
  - `aPersonKnownAtAnotherClinic_isTheSamePerson`: the file gets the existing `person` row, and the answer says nothing about the other clinic.
  - `under21_isRefused_andTheFileStays`: 422 `MINOR_NOT_SUPPORTED_IN_BETA`; the file still waits, with its visit.
  - `alreadyAPatientHere_is409_withTheirFile`: `PATIENT_EXISTS` with `match`; the file is unchanged; one `SEARCH_RESULT_SHOWN` row for the match. Same for a passport.
  - `aSimilarPatient_warnsFirst`: 409 `POSSIBLE_DUPLICATE`, never naming the file itself; with the tick 200.
  - `aFileWithAnId_is409` `PATIENT_HAS_ID`; `anInvalidId_is400` (`NATIONAL_ID_INVALID`), and a passport without the adult tick is 400 `ADULT_ATTESTATION_REQUIRED`; `anotherClinicsFile_is404`; `anAdmin_is403`.
  - `theNumberIsNowhere`: after a success and after each refusal, the 14 digits are in no response and in no column of `patient`, `person` or `access_log`.
  - `twoFilesAtOnce_oneWins` and `addingWhileRegistering_oneWins`: two threads, one success, one `PATIENT_EXISTS`, one `patient` row for that person. Follow `ClinicStaffRevokeConcurrencyIT`.
  - `anOlderEdit_keepsTheId`: in one transaction load the file and change its address; in a second one add the ID and commit; commit the first: ID, person, birth date, name and the new address are all there.
- [ ] **Step 2: Run** `-Dit.test=PatientAddIdentityIT`. Expected: FAIL, 404 without a code.
- [ ] **Step 3: Take `PatientIdentities` out of `register`.** Run `-Dit.test=PatientRegisterIT`. Expected: PASS, unchanged.
- [ ] **Step 4: Implement `WaitingPatientService.addIdentity(long patientId, AddIdentityRequest request)`.** Order: `check`, `lock`, load the file (404), `PATIENT_HAS_ID`, `claim`, soft duplicate, `identify`.
- [ ] **Step 5: Name the endpoint, regenerate the contract, and run** `PatientAddIdentityIT,PatientRegisterIT,PatientWithoutIdIT,PatientFindIT`, then the unit tests. Expected: PASS.
- [ ] **Step 6: Commit** `feat(patients): add the ID to a file that waits for one`

### Task 3: Link two files, and what staff see (API)

**Files:**
- Create: `patient/{PatientFiles,PatientLinkService}.java`, `service/StaffGrants.java`, `web/PatientLinkController.java`, `web/dto/{LinkPatientRequest,PatientFileRef}.java`
- Modify: `visit/{VisitService,VisitViews}.java`, `review/{DisputeAnswers,DisputeReportService}.java`, `portal/PortalAccessService.java`, `patient/{Patient,PatientService,WaitingPatientService}.java`, `repository/{PatientRepository,VisitRepository}.java`, `service/DomainError.java`, `audit/AuditAction.java`, `web/dto/{PatientResponse,VisitResponse}.java`, `docs/api/contract.txt` (generated)
- Test: `web/PatientLinkIT.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `PatientFileNumbers.lock`.
- Produces:
  - `POST /api/v1/patients/{id}/link`, body `LinkPatientRequest(@NotNull Long mainPatientId)`, and `POST /api/v1/patients/{id}/unlink`, no body. Both DOCTOR with an active grant here, both answer 200 with the `PatientResponse` of `{id}`, the file without an ID.
  - `PatientFiles`: `List<Patient> linkedTo(long patientId)` (by file number), `List<Long> idsWith(long patientId)` (the file, then its linked ones), `Long personOf(Patient file)` (its own person, or its main file's, or null).
  - `PatientFileRef(Long id, Long fileNo)`. `PatientResponse` gains `PatientFileRef linkedTo` and `List<PatientFileRef> linkedFiles` (left out when empty). `VisitResponse` gains `PatientFileRef fromFile`, set only when the visit comes from another file than the one asked for.
  - `StaffGrants.active(StaffType... types): Optional<Long>`, moved from `PortalAccessService.activeGrant`.
  - Errors, all 409: `PATIENT_FILE_LINKED` ("This file is linked to another one; use that one"), `PATIENT_NOT_LINKED` ("This file is not linked"), `PATIENT_LINK_NEEDS_ID` ("The other file has no ID yet; add its ID first").
  - `AuditAction.PATIENT_FILES_LINKED`, `PATIENT_FILES_UNLINKED`.

- [ ] **Step 1: Write the failing tests** in `PatientLinkIT`:
  - `linking_showsTheEmergencyVisitsInTheMainFile`: newest first among the main file's own, each with `from_file` 61; a correction stays nested; the main file's `linked_files` and the other's `linked_to` name each other; no `visit` row changed.
  - `linking_writesOneRowOnEachFile`, and reading the main file's visits writes one `VIEW_VISIT_HISTORY` row per file.
  - `undoing_putsEverythingBack`: the visits leave the main file and stay in their own, and the file waits for an ID again; one row on each file.
  - `aLinkedFile_takesNoNewVisits`: 409 `PATIENT_FILE_LINKED`; correcting an old visit still works. Adding an ID to it, or linking it again, is 409 `PATIENT_FILE_LINKED`.
  - `aLinkedFile_leavesTheListTheNameSearchAndTheWarning`, and its file number still finds it.
  - `theMainFileNeedsAnId`: `PATIENT_LINK_NEEDS_ID`, also for a file linked to itself. A file that has an ID can't be linked to another: `PATIENT_HAS_ID`. Undoing twice: `PATIENT_NOT_LINKED`.
  - `anotherClinicsFile_is404` on either side; `onlyADoctorLinks`: nurse, reception and administrator 403, a doctor whose grant was revoked 403 `DOCTOR_GRANT_REQUIRED`.
  - `theDoctorWhoWasThePatient_cannotCorrectOrAnswer`: the visit is reported (insert the review by SQL); correcting is `SELF_VISIT`, replying and withdrawing as doctor and administrator `OWN_REPORT`.
  - `reports_nameTheMainFile`: the report's `file_no` is the main file's; after an undo it is the emergency file's.
  - `linkingAndAddingTheIdAtOnce_oneWins`: two threads; the row is either linked or has an ID, never both, and the loser gets a 409 with one of the codes above.
- [ ] **Step 2: Run** `-Dit.test=PatientLinkIT`. Expected: FAIL, 404 without a code.
- [ ] **Step 3: Implement the link and its undo.** Order: active doctor grant, `lock`, both files (404), the checks above.
- [ ] **Step 4: Use `PatientFiles` in every staff reader.** `VisitService.history` reads `findVisitHistory(Collection<Long> patientIds)` and writes its audit rows itself; `rejectSelfVisit` and `DisputeAnswers.rejectOwnReport` compare `personOf`; `create` refuses a linked file; `DisputeReportService` takes the main file's number and logs that file; the name search and the soft duplicate add `mainPatientId is null`.
- [ ] **Step 5: Name both endpoints, regenerate the contract, and run** `PatientLinkIT,VisitHistoryIT,VisitRecordIT,VisitAmendIT,VisitDisputeIT,VisitWithdrawIT,ClinicReportIT,PatientFindIT,PatientAddIdentityIT,PortalAccessIT`, then the unit tests. Expected: PASS.
- [ ] **Step 6: Commit** `feat(patients): a doctor links an emergency file to the patient's own`

### Task 4: The portal follows the link (API)

**Files:**
- Modify: `repository/{PortalVisitRepository,PortalReviewRepository}.java`
- Test: `web/PortalLinkedFileIT.java`

**Interfaces:**
- Consumes: `main_patient_id`, `POST …/link` and `…/unlink`.
- Produces: `findVisible`, `findReviews` and `findAnswers` also return visits of files whose `main_patient_id` is the account's file, at the same clinic. `patientId` and `personId` in a row are the main file's, so the access log names the file the patient has access to.

- [ ] **Step 1: Write the failing tests** in `PortalLinkedFileIT`:
  - `aLinkedVisit_isInThePatientsList_andOpens`, with its notes; the log rows name the main file.
  - `aHiddenVisit_staysHidden`; a file that isn't linked shows nothing.
  - `thePatientCanReportIt_andReadsTheAnswer`.
  - `afterAnUndo_itIsGone`: not in the list; opening, confirming and reporting it are 404 `VISIT_NOT_FOUND`; the doctor still sees the visit with its report in the emergency file, and it is still in the administrator's Reports list.
  - `removedAccess_hidesBoth`: after the clinic removes portal access, neither file's visits show.
- [ ] **Step 2: Run** `-Dit.test=PortalLinkedFileIT`. Expected: FAIL, the list is empty.
- [ ] **Step 3: Change the three queries.** Join the account's file `p`, then `JOIN patient f ON f.facility_id = p.facility_id AND (f.id = p.id OR f.main_patient_id = p.id)`, and take visits by `f.id`.
- [ ] **Step 4: Run** `PortalLinkedFileIT,PortalVisitsIT,PortalReviewIT,PortalVisitsSnapshotIT,PortalProfileIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(portal): the patient reads the visits of a linked emergency file`

### Task 5: Screens: open a file, the waiting list, add the ID

**Files:**
- Create: `frontend/src/screens/patients/{NoIdDialog,WaitingList,AddIdDialog,IdentityFields,DuplicateNotice}.tsx`
- Modify: `api/patients.ts`, `screens/patients/{PatientsPage,NewPatientDialog,PatientFile,EditDetailsDialog,PortalAccessPanel}.tsx`, `screens/patients/shared.ts`, `i18n/messages.ts`, `styles/admin.css`
- Test: `screens/patients/noId.test.tsx`

**Interfaces:**
- Consumes: Tasks 1 and 2.
- Produces:
  - `patientsApi.openWithoutId(input: NewWithoutId): Promise<Patient>`, `.waiting(cursor?): Promise<{ items: WaitingPatient[]; total: number; nextCursor: string | null }>`, `.addIdentity(id, input: NewPatient): Promise<Patient>`. `IdentifierType` gains `'NONE'`; `fullName` becomes `string | null` in `Patient` and `PatientSummary`; `PatientSummary` gains `identifierType`; `Patient` gains `description`, `linkedTo`, `linkedFiles`.
  - `IdentityFields` (ID type, number, passport, adult tick) and `DuplicateNotice`, taken out of `NewPatientDialog` and used by both forms. `DuplicateNotice` takes `onSamePerson?: (match: PatientSummary) => void`, which Task 6 fills in.
  - `PatientName({ name })`: the name in `<bdi>`, or "Unidentified". Every screen that shows a patient's name uses it.

Copy (`patients.noId.*` unless the key is given in full):

| Key | en | ar |
|---|---|---|
| `open` | No ID on hand | مفيش إثبات معاه |
| `title` | Open a file without an ID | افتح ملف من غير إثبات |
| `intro` | Fill in what you know, or nothing. You can add the ID later. | اكتب اللي تعرفه، أو متكتبش حاجة. تقدر تضيف الإثبات بعدين. |
| `minor` | If you know the patient is under 21, they can't be registered during the Beta. | لو عارف إن المريض أقل من 21 سنة، مينفعش يتسجّل في النسخة التجريبية. |
| `description` | Description (optional) | وصف (اختياري) |
| `descriptionHint` | To tell unknown patients apart, like "about 40, blue jacket". No ID or phone numbers. | عشان نفرّق بين المرضى المجهولين، زي "حوالي 40 سنة، جاكت أزرق". من غير أرقام إثبات أو موبايل. |
| `longNumber` | Don't write an ID or phone number here. | متكتبش رقم إثبات أو موبايل هنا. |
| `submit` / `submitting` | Open file / Opening… | افتح الملف / جارٍ الفتح… |
| `unidentified` | Unidentified | مجهول الهوية |
| `tag` | No ID yet | من غير إثبات |
| `waiting` | Waiting for ID ({n}) | مستنيين الإثبات ({n}) |
| `more` | Show more | اعرض أكتر |
| `notice` | This file has no ID yet. Add it when you have it. | الملف ده لسه من غير إثبات. ضيفه لما يبقى معاك. |
| `add` | Add ID | ضيف الإثبات |
| `addTitle` | Add the patient's ID | ضيف إثبات المريض |
| `adding` | Adding… | جارٍ الإضافة… |
| `addMinor` | This ID is for someone under 21, so it can't be added during the Beta. The file and its visits stay. | الإثبات ده لحد أقل من 21 سنة، فمينفعش يتضاف في النسخة التجريبية. الملف وزياراته هيفضلوا زي ما هم. |
| `hasId` | Someone already added an ID to this file. | حد ضاف إثبات للملف ده خلاص. |
| `portal` | Portal access opens after the ID is added. | دخول البوابة بيتفتح بعد إضافة الإثبات. |

- [ ] **Step 1: Write the failing tests** in `noId.test.tsx`, each for `en` and `ar` where it checks copy:
  - A doctor and a nurse see "No ID on hand"; reception doesn't.
  - Submitting the empty form posts `{}` and opens the new file. A name of one letter, a bad mobile and a long number in the description are refused in the form, with nothing sent.
  - The possible-duplicate answer shows the candidate with a link to its file and the tick; changing the name clears both.
  - The list shows "Unidentified", file number, sex, description and time; "Show more" adds the next page without repeats; with none waiting, the section isn't there. A failed list leaves search usable and offers a retry.
  - Adding an ID in the file of a patient without a name asks for name and mobile; success shows the normal file under the same number, without the notice.
  - Under 21 shows `addMinor` before sending when the number shows it, and also on the server's answer. `PATIENT_HAS_ID` shows `hasId` and reloads the file.
  - `PATIENT_EXISTS` names the existing file with a link to it.
  - A search result without a name reads "Unidentified" with the "No ID yet" tag. The edit form of such a file has sex and description and may leave the name empty; a file with an ID has neither field.
  - The portal panel shows `portal` and no buttons.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/patients/noId.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Take the shared parts out of `NewPatientDialog`.** Run `npx vitest run src/screens/patients/patients.test.tsx`. Expected: PASS, unchanged.
- [ ] **Step 4: Implement the dialogs, the list and the file's notice.** The list sits between the search form and its results; "No ID on hand" is a secondary button before "New patient".
- [ ] **Step 5: Run** `cd frontend && npm test && npm run typecheck`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(patients): screens for files without an ID`

### Task 6: Screens: link and undo

**Files:**
- Create: `frontend/src/screens/patients/{LinkFileDialog,UndoLinkDialog}.tsx`
- Modify: `api/{patients,visits}.ts`, `screens/patients/{PatientFile,AddIdDialog,VisitsPanel}.tsx`, `i18n/messages.ts`, `styles/admin.css`
- Test: `screens/patients/linkFiles.test.tsx`

**Interfaces:**
- Consumes: Task 3; `DuplicateNotice.onSamePerson`.
- Produces: `patientsApi.link(id: number, mainPatientId: number): Promise<Patient>`, `.unlink(id: number): Promise<Patient>`; `Visit.fromFile: { id: number; fileNo: number } | null`. `LinkFileDialog({ file, match?, onClose, onLinked })`: with `match` it opens at the confirmation, without it asks for a file number and finds it through `patientsApi.search`.

Copy (`patients.link.*`):

| Key | en | ar |
|---|---|---|
| `start` | Same person as another file? | نفس الشخص في ملف تاني؟ |
| `title` | Link to the patient's file | اربط بملف المريض |
| `fileNo` | File number of the patient | رقم ملف المريض |
| `find` | Find | دوّر |
| `notFound` | No file with this number has an ID. | مفيش ملف بالرقم ده عليه إثبات. |
| `confirm` | Is this the same person as {name}, file {fileNo}? | ده نفس الشخص {name}، ملف {fileNo}؟ |
| `effect` | The visits here will show in file {fileNo}. The patient can read them in the portal, except the ones hidden from them. | زيارات الملف ده هتظهر في ملف {fileNo}. المريض هيقدر يقراها في البوابة، ما عدا المخفية عنه. |
| `yes` | Yes, link them | أيوه، اربطهم |
| `askDoctor` | If this is the same person, ask a doctor to link the two files. | لو ده نفس الشخص، اطلب من دكتور يربط الملفين. |
| `linkedTo` | This file is linked to file {fileNo}. New visits go there. | الملف ده مربوط بملف {fileNo}. الزيارات الجديدة بتتسجّل هناك. |
| `openMain` | Open file {fileNo} | افتح ملف {fileNo} |
| `linkedFile` | Emergency file {fileNo} is linked to this file. | ملف الطوارئ {fileNo} مربوط بالملف ده. |
| `from` | From emergency file {fileNo} | من ملف الطوارئ {fileNo} |
| `undo` | Undo link | الغي الربط |
| `undoBody` | The visits will leave file {fileNo} and the patient's portal. They stay in this file. | الزيارات هتتشال من ملف {fileNo} ومن بوابة المريض، وهتفضل في الملف ده. |
| `changed` | Someone changed this file. Check it and try again. | حد غيّر الملف ده. راجعه وجرّب تاني. |

- [ ] **Step 1: Write the failing tests** in `linkFiles.test.tsx`:
  - After `PATIENT_EXISTS` a doctor gets "Same person as another file?" and lands on the confirmation with that name and number; a nurse and reception read `askDoctor`.
  - From the file, a doctor types a number (Arabic digits too), sees who it is, and confirms; nothing is linked before the yes. An unknown number, this file's own and a file without an ID read `notFound`.
  - A linked file shows `linkedTo` with a link to the main file, and has no "Record visit", "Add ID" or link button. Only a doctor sees "Undo link"; after confirming, the normal notice is back.
  - The main file shows `linkedFile` with a link to it, and each such visit its "From emergency file 61" tag.
  - Any 409 while linking or undoing shows `changed` and reloads the file.
- [ ] **Step 2: Run** `npx vitest run src/screens/patients/linkFiles.test.tsx`. Expected: FAIL.
- [ ] **Step 3: Implement.** Both dialogs use the existing `Dialog`; the confirming button is disabled while busy.
- [ ] **Step 4: Run** `npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(patients): screens to link an emergency file and undo it`

### Task 7: Documents, full checks, fresh review

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (§4.1 register row, the note under §4.2, Unknown #16), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (A4 row)

- [ ] **Step 1: Update both documents:** ported as files without an ID, what differs from the old system (no invented person, the ID can be added, files can be linked), and that guardians are still open.
- [ ] **Step 2: Run the whole backend suite** (`mvn -q verify`), then all integration tests in alphabetical and reverse order. Expected: PASS in each.
- [ ] **Step 3: Look at it in a browser,** in `ar` and `en` at 1280 and 390 wide: the Patients page with and without waiting files, both dialogs, a file without an ID, a linked file, the main file. Expected: no text cut off, no sideways scroll, mixed-script lines in the right order.
- [ ] **Step 4: Push and open the draft PR** from the template, saying why the contract changed and what the migration does.
- [ ] **Step 5: Fresh review** of the whole range on the most capable model, with this plan's Review Focus. Fix Critical and Important findings test-first, then the full suite; list every finding in the PR.
