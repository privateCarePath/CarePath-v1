# Allergies: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Doctors and nurses keep a patient's allergies at the top of the file, one line each with its history, and the patient reads them in the portal.

**Architecture:** Two append-only tables, `allergy_entry` and `allergy_entry_end`. A small `allergy` package owns them: one pure class works out what stands from the rows, and the staff service and the portal both use it, so no screen decides what an empty list means. Changes take the clinic lock that linking files takes.

**Tech Stack:** Java 21, Spring Boot 4.2, Postgres 16; React 18 + TypeScript + Vitest. No new dependency.

**Spec:** `docs/superpowers/specs/2026-12-27-allergies-design.md`

## Global Constraints

- Rules ALG-1 to ALG-12, the API table and the texts of the spec bind every task.
- New error codes: `ALLERGY_NOT_FOUND` 404; `ALLERGY_CHANGED`, `ALLERGY_LISTED`, `ALLERGY_STANDS`, `ALLERGY_LIMIT`, `SELF_ALLERGY` 409; `CARE_GRANT_REQUIRED` 403 (the token says doctor or nurse, but neither role is active any more).
- Request DTOs are `@Valid`: substance `@NotBlank @Size(max = 200)`, reaction `@Size(max = 500)`, reason `@NotBlank @Size(max = 1000)`; trimmed, an empty reaction is null. At most 50 standing allergies per patient; the newest 100 earlier entries are sent.
- No substance, reaction or reason in a log line, an error answer or a `toString`.
- Every endpoint is named in `AuthorizationCoverageTest` and `EndpointRules` (written from the spec's table) and called in `deploy/check/journey.py`.
- `docs/api/contract.txt` is regenerated in each task that changes the API, never edited by hand.
- Screen words exactly as in the spec, in `ar` and `en`. What people typed, and names, sit in `<bdi>`. CSP `'self'`: no inline style.
- Test first. Each task ends with its own tests green; the whole suites run in Task 6.

## Review Focus

1. The allergies can't be read (network, 500, 429): the file, the visit window and the portal show a warning, never "none" and never an old list as if it were new. (Tasks 4 and 5)
2. A doctor links or unlinks an emergency file, or adds an ID, while the file is open: the block shows the new list without a reload. (Task 4)
3. The same allergy typed another way (`Penicillin`, ` penicillin `, `بنسلين`/`بِنسلين`) is refused as already listed, and a really different one never is. (Task 2)
4. A correction that keeps the same substance and changes only what happens is saved, not refused as already listed. (Task 3)
5. "No known allergies" was written, an allergy was added and then removed: every reader gets "nothing written", and the old answer shows under earlier entries. (Tasks 1, 2 and 5)

---

### Task 1: The tables, and what stands

**Files:**
- Create: `src/main/resources/db/migration/V21__allergies.sql`
- Create: `src/main/java/com/carepath/allergy/AllergyEntry.java`, `AllergyEntryEnd.java`, `AllergyKind.java`, `AllergyState.java`, `AllergyEnding.java`, `AllergyRecord.java`, `AllergyPicture.java`
- Create: `src/main/java/com/carepath/repository/AllergyEntryRepository.java`, `AllergyEntryEndRepository.java`
- Test: `src/test/java/com/carepath/migration/V21AllergiesIT.java`, `src/test/java/com/carepath/allergy/AllergyPictureTest.java`, `AppRoleGrantsIT`

**Interfaces — produces:**
- `enum AllergyKind { ALLERGY, NONE_KNOWN }`, `enum AllergyState { LISTED, NONE_KNOWN, NOT_RECORDED }`, `enum AllergyEnding { CORRECTED, REMOVED, OUTDATED }`
- `new AllergyEntry(long patientId, AllergyKind, String substance, String reaction, long recordedBy, StaffType recordedAs)`; `new AllergyEntryEnd(long entryId, long endedBy, String reason, Long replacedBy)`; both `@Immutable` and tenant-scoped, like `Visit`
- `record AllergyRecord(AllergyEntry entry, AllergyEntryEnd end)`, `end` null while nothing ended it
- `AllergyEntryRepository.findRecords(Collection<Long> patientIds): List<AllergyRecord>`: one query with a left join, so an entry and its end always come from the same moment
- `record AllergyPicture<T>(AllergyState state, List<T> allergies, T noneKnown, List<Past<T>> earlier)`, `record Past<T>(T row, AllergyEnding ending)`; `static <T> AllergyPicture<T> of(Collection<T> rows, Shape<T> shape)`; `record Shape<T>(ToLongFunction<T> id, Function<T, AllergyKind> kind, Function<T, AllergyEnding> ended)`, where `ended` is null for a row that nothing ended

What stands, for `of`: standing allergies are the `ALLERGY` rows without an end, oldest first. `noneKnown` is the newest `NONE_KNOWN` row without an end, but only when no allergy stands and its id is higher than the id of every `ALLERGY` row, ended ones included. Every other row is `earlier`, newest first; a `NONE_KNOWN` row without an end is there as `OUTDATED`.

- [ ] **Step 1: Failing tests.** `AllergyPictureTest`:
  - `nothing_isNotRecorded`; `oneAllergy_isListed`; `noneKnown_alone`.
  - `noneKnown_thenAnAllergy_thenItsRemoval_isNotRecorded`: `state` is `NOT_RECORDED`; `earlier` holds the allergy as `REMOVED` and the answer as `OUTDATED`.
  - `noneKnown_afterARemovedAllergy_counts`; `aStandingAllergy_winsOverANewerNoneKnown` (two linked files); `ofTwoAnswers_theNewestCounts`.
  - `aCorrection_leavesOneLine`: the new row stands, the old one is `CORRECTED`.

  `V21AllergiesIT`:
  - `rowsCantBeChangedOrDeleted`: UPDATE and DELETE on both tables are refused, as the owner of the tables and as `carepath_app`.
  - `anAllergyNeedsASubstance_andNoneKnownHasNone` (`ck_allergy_entry_substance`; blank counts as missing); `aRowNeedsADoctorOrANurse`.
  - `anEntryEndsOnce` (`ux_allergy_entry_end_entry`); `anEndNeedsAReason`.
  - `anotherClinicsPatientOrEntry_isRefused`: a row whose `facility_id` isn't the patient's, or the entry's, breaks its foreign key.
- [ ] **Step 2: Run** `mvn -q -B -Dtest=AllergyPictureTest test`, then `mvn -q -B -Dit.test=V21AllergiesIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`. Expected: FAIL, no such class; relation `allergy_entry` does not exist.
- [ ] **Step 3: Write V21.** `allergy_entry`: `id BIGSERIAL`, `facility_id`, `patient_id`, `kind VARCHAR(10)`, `substance VARCHAR(200)`, `reaction VARCHAR(500)`, `recorded_by` → `app_user`, `recorded_as VARCHAR(20)` in (`DOCTOR`, `NURSE`), `created_at TIMESTAMPTZ DEFAULT now()`; foreign key `(facility_id, patient_id)` → `patient (facility_id, id)`; `UNIQUE (facility_id, id)`; index on `patient_id`. `allergy_entry_end`: `id`, `facility_id`, `entry_id`, `ended_by` → `app_user`, `reason VARCHAR(1000)` not blank, `replaced_by` nullable and unique, `created_at`; `(facility_id, entry_id)` and `(facility_id, replaced_by)` → `allergy_entry (facility_id, id)`. Triggers for UPDATE and DELETE on both, with a function of their own. Conditional grants: SELECT, INSERT and the sequences.
- [ ] **Step 4: Entities, repositories and `AllergyPicture`.**
- [ ] **Step 5: Run** both tests, `AppRoleGrantsIT` and `TenantArchitectureTest`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(allergies): the tables, and what stands (V21)`

### Task 2: Reading, adding, and "no known allergies"

**Files:**
- Create: `allergy/AllergyService.java`, `web/AllergyController.java`, `web/dto/AllergyListResponse.java`, `web/dto/AddAllergyRequest.java`
- Modify: `service/DomainError.java`, `audit/AuditAction.java` (`VIEW_ALLERGIES`, `UPDATE_ALLERGIES`, `PORTAL_VIEW_ALLERGIES`), `audit/PatientActivity.java` (`ALLERGIES`; the portal's action has no group), `patient/PatientFiles.java`
- Modify: `frontend/src/screens/access/AccessLogPage.tsx`, `frontend/src/screens/portal/PortalAccessLog.tsx`, `frontend/src/i18n/messages.ts` (the log's words only: `AuditActionWordingTest` needs them)
- Test: `web/AllergyIT.java`, `web/AllergyLinkedFilesIT.java`, `PatientActivityTest`, `AuthorizationCoverageTest`, `EndpointRules`, `ClinicWorld` (`final long allergy`), `LogPrivacyIT`, `accessLogPage.test.tsx`, `accessLog.test.tsx`

**Interfaces — consumes:** Task 1's names. **Produces:**
- `PatientFiles.together(Patient file): List<Patient>`: the main file first, then the files linked to it by file number, whichever of them is asked for
- `AllergyService.list(long patientId)`, `add(long patientId, String substance, String reaction)`, `noneKnown(long patientId)`: all `AllergyListResponse`
- `AllergyListResponse(AllergyState state, List<Line> allergies, Line noneKnown, List<Earlier> earlier)`; `Line(long id, String substance, String reaction, String recordedBy, StaffType recordedAs, OffsetDateTime recordedAt, PatientFileRef fromFile)`; `Earlier(long id, AllergyKind kind, String substance, String reaction, String recordedBy, StaffType recordedAs, OffsetDateTime recordedAt, PatientFileRef fromFile, AllergyEnding ending, String endedBy, OffsetDateTime endedAt, String reason)`. `fromFile` only for a line from an emergency file.
- `GET /patients/{patientId}/allergies` 200, `POST` the same 201, `POST …/allergies/none-known` 200. `@PreAuthorize("hasAnyRole('DOCTOR','NURSE')")` on the service and the controller.

- [ ] **Step 1: Failing tests.** `AllergyIT`:
  - `aNewFile_saysNotRecorded`; `aNurseAdds_andADoctorReadsWhoAndWhen` (`recorded_as` is `NURSE`); `someoneWhoIsBoth_writesAsADoctor`.
  - `receptionAndAdministrators_are403`, on all three paths; `anUncheckedDoctor_readsAndAdds`; `aRevokedNurse_is403` (`CARE_GRANT_REQUIRED`) and writes nothing.
  - `anotherClinicsPatient_is404`, reading and adding; no row and no log line.
  - `inTheirOwnFile_nobodyWrites` (409 `SELF_ALLERGY`), a nurse and a doctor; reading stays open.
  - `theSameAllergy_isListedOnce` (409 `ALLERGY_LISTED`): `Penicillin`, ` PENICILLIN `, `بنسلين` against `بِنسلين`. `Penicillin V` is another allergy.
  - `noneKnown_isRefusedWhileAnAllergyStands` (409 `ALLERGY_STANDS`); `noneKnown_twice_writesOneRow`; `anAllergy_outdatesIt`.
  - `theFiftyFirst_isRefused` (409 `ALLERGY_LIMIT`); `blankOrTooLong_is400`.
  - `twoAtOnce`: the same allergy from two people leaves one line; an allergy and "none known" at once leave the allergy standing (repeated 20 times).
  - `eachReadAndChange_isLogged`: `VIEW_ALLERGIES`, and `UPDATE_ALLERGIES` for an allergy and for "none known" alike; a refused change logs nothing.

  `AllergyLinkedFilesIT`:
  - `bothFilesShowOneList`: an allergy in the emergency file and "none known" in the main one; both paths answer `LISTED`, and the line has `from_file`. Reading logs one line on each file.
  - `undoingTheLink_separatesThem`; `aLinkedFile_takesNoNewLine` (409 `PATIENT_FILE_LINKED`, both POSTs); `theLimitAndTheDoubleCheck_countBothFiles`; `aDoctorWhoIsTheMainFilesPatient_cantWrite`.

  `LogPrivacyIT`: a substance and a reaction appear in no log line, also when the request is refused.
- [ ] **Step 2: Run** `-Dit.test='Allergy*IT'`. Expected: FAIL, 404 on the paths.
- [ ] **Step 3: Implement.** Order of a change: active grant (`DOCTOR` before `NURSE`), `fileNumbers.lock(clinic)`, patient, linked file, own file, then the rules on `findRecords` of every file in `together`. "The same allergy" compares `ArabicNameNormalizer.normalize` of both. `noneKnown` with one standing writes nothing and answers the list. The answer after a change is read again from the database; every file in `together` gets the log line.
- [ ] **Step 4: Regenerate the contract, run** the tests above, `PatientActivityTest`, `AuditActionWordingTest`, `AuthorizationCoverageTest`, `EveryEndpointNegativeIT`, `LogPrivacyIT`, `ClinicAccessLogIT`, `PortalAccessLogIT` and the two frontend log tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(allergies): read, add, and "no known allergies" (API)`

### Task 3: Correcting and removing

**Files:**
- Create: `web/dto/CorrectAllergyRequest.java`, `web/dto/RemoveAllergyRequest.java`
- Modify: `allergy/AllergyService.java`, `web/AllergyController.java`
- Test: `web/AllergyChangeIT.java`, `DoctorGateIT`, `AuthorizationCoverageTest`, `EndpointRules`

**Interfaces — produces:**
- `AllergyService.correct(long entryId, String substance, String reaction, String reason)`, `remove(long entryId, String reason)`: `AllergyListResponse`
- `POST /allergies/{id}/correct` 201, `POST /allergies/{id}/remove` 200. `hasRole('DOCTOR')`, then the active doctor grant, then `DoctorGate`.

- [ ] **Step 1: Failing tests.** `AllergyChangeIT`:
  - `aCorrection_replacesTheLine`: one standing line with the doctor's name; the old one under `earlier` as `CORRECTED` with the reason. The old row is byte for byte the same.
  - `onlyWhatHappensChanged_isSaved`; `intoAnotherListedAllergy_isRefused` (409 `ALLERGY_LISTED`).
  - `aRemoval_needsAReason`; `removingTheLastOne_saysNotRecorded`, also after an older "none known".
  - `noneKnown_canBeRemoved_butNotCorrected` (404 `ALLERGY_NOT_FOUND`).
  - `aNurse_is403`; `anUncheckedDoctor_is403` (in `DoctorGateIT`, both paths); `aRevokedDoctor_is403`.
  - `anotherClinicsLine_is404`; `inTheirOwnFile_aDoctorCant`.
  - `alreadyChanged_is409` (`ALLERGY_CHANGED`): corrected, removed or outdated before. `twoAtOnce_oneWins`: a correction and a removal together leave one end and one answer of 409 (repeated 20 times).
  - `aLineFromAnEmergencyFile_isCorrectedInItsOwnFile`: after undoing the link, the corrected line is in the emergency file.
- [ ] **Step 2: Run** `-Dit.test='AllergyChangeIT,DoctorGateIT'`. Expected: FAIL, 404.
- [ ] **Step 3: Implement** under the same lock and order as Task 2. The line being corrected isn't compared with itself, and doesn't count towards the 50. A clash on `ux_allergy_entry_end_entry` is `ALLERGY_CHANGED` too.
- [ ] **Step 4: Regenerate the contract, run** `Allergy*IT`, `DoctorGateIT`, `AuthorizationCoverageTest` and `EveryEndpointNegativeIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(allergies): a checked doctor corrects or removes a line (API)`

### Task 4: The staff pages

**Files:**
- Create: `frontend/src/api/allergies.ts`, `frontend/src/screens/patients/useAllergies.ts`, `AllergiesPanel.tsx`, `AllergyAnswer.tsx`, `AllergyDialog.tsx`, `RemoveAllergyDialog.tsx`, `NoneKnownDialog.tsx`, `allergies.test.tsx`
- Modify: `PatientFile.tsx`, `VisitsPanel.tsx`, `RecordVisitDialog.tsx`, `testKit.tsx`, `i18n/messages.ts`, `styles/admin.css`

**Interfaces — consumes:** the API of Tasks 2 and 3. **Produces:**
- `allergiesApi.list(patientId)`, `.add(patientId, { substance, reaction? })`, `.noneKnown(patientId)`, `.correct(id, { substance, reaction?, reason })`, `.remove(id, reason)`: `Promise<AllergyList>`, the wire shape in camelCase
- `useAllergies(patientId, version): { load: 'loading' | 'failed' | AllergyList, refresh(): Promise<void>, set(list): void }`; it reads again when `version` changes. `PatientFile` makes `version` from the file's link and linked files, and holds the one hook that the panel and the visit window share.
- `<AllergyAnswer load onRetry>`: the three answers and the warning, without buttons

- [ ] **Step 1: Failing tests** in `allergies.test.tsx`, `ar` and `en` where words show:
  - The three answers, each with its words and an icon with a text; who, job and date; an emergency file's line names it; earlier entries open and close, with ending, who, when and reason.
  - `aFailedRead_warns`: 500 and a lost network show the spec's sentence and Try again; the page has neither "No known allergies" nor "No allergies written here". The same in the visit window, where Save still works.
  - A nurse has Add and No known allergies, no Correct or Remove; a verified doctor has all; an unchecked doctor has what a nurse has. Reception sees the one line and no request is made.
  - Add: the "patient can read" line, an empty substance can't be sent, one press sends one request, the block shows the answer without another read. No known allergies asks first. `ALLERGY_LISTED`, `ALLERGY_LIMIT`, `SELF_ALLERGY` and `DOCTOR_NOT_VERIFIED` keep what was typed and show a sentence; `ALLERGY_CHANGED` closes the window, reads again and shows its sentence.
  - `linking_undoing_andAddingAnId_readAgain`. A linked file shows the list without buttons.
  - The visit window reads again when it opens, shows the last list until the answer comes, and swaps it for the warning if the read fails.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/patients`. Expected: FAIL, no allergies block.
- [ ] **Step 3: Implement.** The block stands between the notices and the details, across the page's width. Dialogs, notices and tags use the classes the visit dialogs use. A read that answers after a newer one, or after a change, is dropped (`latestRead`, as in `VisitPrintPage`).
- [ ] **Step 4: Run** the same command and `npm run typecheck`. Other files' tests change only where they list the expected requests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(allergies): the block on the patient's file`

### Task 5: The portal

**Files:**
- Create: `repository/PortalAllergyRepository.java`, `portal/PortalAllergyRow.java`, `portal/PortalAllergyService.java`, `web/dto/PortalAllergiesResponse.java`, `frontend/src/screens/portal/PortalAllergies.tsx`, `frontend/src/screens/portal/allergies.test.tsx`
- Modify: `web/PortalController.java`, `frontend/src/api/portal.ts`, `PortalHome.tsx`, `i18n/messages.ts`
- Test: `web/PortalAllergiesIT.java`, `AuthorizationCoverageTest`, `EndpointRules`, the portal tests that open the home page

**Interfaces — consumes:** `AllergyPicture.of`. **Produces:**
- `GET /portal/allergies`: `List<PortalAllergiesResponse>`; `PortalAllergiesResponse(String clinic, AllergyState state, List<Line> allergies, OffsetDateTime noneKnownAt)`, `Line(String substance, String reaction, OffsetDateTime recordedAt)`; one item per linked clinic, in the order `/portal/me` lists them
- `portalApi.allergies(): Promise<PortalAllergies[]>`

- [ ] **Step 1: Failing tests.** `PortalAllergiesIT`:
  - `eachLinkedClinic_withItsAnswer`: one listed, one none known, one not recorded.
  - `noStaffName_noReason_noEarlierEntry` anywhere in the answer's text; `aRemovedAllergy_isGone`; `noneKnown_thenAnAllergyRemoved_isNotRecorded`.
  - `anEmergencyFileLinkedToTheirs_counts`; `removedAccess_endsIt`; `aSuspendedClinic_stays`; `anotherPatientsAllergies_neverShow`.
  - `eachRead_logsOneLinePerFile` (`PORTAL_VIEW_ALLERGIES`), which the patient's own access log leaves out; `itSpendsTheSharedAllowance` (the 31st read in a minute is 429).

  `allergies.test.tsx`: the three answers in both languages; a failed read warns and never says "none"; a read refused with 429 says to wait; the last line is there; someone without a clinic gets no block.
- [ ] **Step 2: Run** `-Dit.test=PortalAllergiesIT` and `npx vitest run src/screens/portal`. Expected: FAIL.
- [ ] **Step 3: Implement.** The query starts at the account's active links, as `PortalVisitRepository` does, and brings every row of the patient's files with whether something ended it. The service runs `AllergyPicture.of` per clinic, in one snapshot with the log line, and spends the read first.
- [ ] **Step 4: Regenerate the contract, run** the tests above, `Portal*IT` and `EveryEndpointNegativeIT`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(allergies): the patient reads them in the portal`

### Task 6: Documents and the whole check

- [ ] **Step 1: The release check.** `journey.py`: the nurse adds an allergy in Arabic, the doctor adds and corrects one, removes one, writes "none known" in the other clinic, and the patient reads them. `seen` gains "the allergies" and "the allergies, to the patient", so a restored backup is checked for them.
- [ ] **Step 2: Documents.** `README.md`: the block and the portal's list. Roadmap: the next decision number for "allergies only, one line each" with the spec, Unknown #2 closed, a done row. `PORT-CHECKLIST.md`: the six old endpoints and their tests, each ported, changed or dropped with the reason. `docs/LATER.md`: long-term illnesses, asking again after some time, allergies in the PDF and on the printed visit. In the pull request, for release day: every file starts with "nothing written".
- [ ] **Step 3: Whole suites.** `mvn -q verify`, then `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: all green, no skipped test. Then the release check on a fresh image. Expected: every part passes.
- [ ] **Step 4: In a browser,** ar and en, 390 and 1280 px: the three answers, the warning, earlier entries, each window, the visit window, the portal; `Penicillin` with an Arabic reaction on the Arabic page. Look at each picture for direction, overflow and mixed text.
- [ ] **Step 5: Commit** `docs: allergies`
- [ ] **Step 6: Fresh review** of the whole branch by a new reviewer agent on the most capable model available, with this plan's Review Focus. Critical and Important findings are fixed test-first, then Step 3 again.
- [ ] **Step 7: Push once and open a draft pull request** with the "Fresh review" section and why the contract changed.
