# Who opened a file: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A clinic administrator finds, from a file number and a day, which staff member did what in a patient's file.

**Architecture:** The administrator's log moves from the patient's internal id to the file number, with an optional day and a choice of two lists. `PatientActivity.shownActions()`, which the patient's page uses, decides the default list. One new page in the clinic shell. No table, no migration.

**Tech Stack:** Java 21, Spring Boot 3.5, Postgres 16; React 18 + TypeScript + Vitest. Nothing new.

**Spec:** `docs/superpowers/specs/2026-12-24-admin-access-log-design.md` (approved by the owner on 2026-12-24)

## Global Constraints

- `hasRole('ADMIN')` only. Named in `AuthorizationCoverageTest`. Not in `PendingClinicSetup`, so a clinic in review is refused.
- Another clinic's file number answers the same 404 `PATIENT_NOT_FOUND` as an unknown one.
- The response holds no patient name, no internal id as a field, no visit content, no national ID.
- Reading it writes no `access_log` row.
- `size` 1 to 100, 25 by default; anything else, a broken cursor, or a day outside 2000 to 2999 is `INVALID_PAGINATION`.
- A day is a day in `Africa/Cairo`.
- Screen copy word for word from the spec's two tables, in both `ar` and `en`. CSP `'self'` only.
- The contract file is generated: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`, never by hand.
- Commit trailer lines as in the branch's last commit. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **The clock changes on the chosen day** (Egypt, 24 April 2026 at 00:00): the day's list has no line of the next day and misses none of its own. Test in Task 1.
2. **Two quick searches, the first answered last:** the page shows the second file, never file 12's lines under "File 15". Test in Task 2.
3. **The file number typed in Arabic digits or with spaces:** it finds the file. Test in Task 2.
4. **Hand-edited or old addresses** (`?file=abc`, `?day=nonsense`): the page asks for a number or drops the day, and sends no broken request. Test in Task 2.
5. **An action or job the page doesn't know,** after a server update: the line still shows its time and name, without the raw code. Test in Task 2.

---

### Task 1: The log by file number (API)

**Files:**
- Create: `src/main/java/com/carepath/web/ClinicAccessLogController.java`
- Delete: `src/main/java/com/carepath/web/PatientAccessLogController.java`
- Modify: `audit/AccessLogReader.java`, `repository/AccessLogRepository.java`, `web/dto/AccessLogPage.java`, `docs/api/contract.txt` (generated)
- Test: rename `web/PatientAccessLogIT.java` to `web/ClinicAccessLogIT.java`; modify `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: `PatientRepository.findByFileNo(Long)`, `.findById(Long)`, `.findByMainPatientIdOrderByFileNoAsc(long)`; `KeysetCursor`; `PatientActivity.shownActions()`.
- Produces:
  - `AccessLogReader.page(long fileNo, LocalDate day, boolean everything, String cursorToken, Integer size): AccessLogPage`
  - `AccessLogRepository.page(Long facilityId, Long patientId, boolean everything, Collection<String> actions, OffsetDateTime at, Long id, int limit): List<Object[]>`, columns as `firstPage` has today. It replaces `firstPage` and `pageAfter`.
  - `record AccessLogPage(long fileNo, Long linkedTo, List<Long> linkedFiles, List<AccessLogEntry> items, String nextCursor)`; `linkedTo` and `nextCursor` are left out when null. `linkedTo` and `linkedFiles` are file numbers.
  - `GET /api/v1/clinic/access-log?file_no=&day=&everything=&cursor=&size=`

- [ ] **Step 1: Move the tests.** Rename the class; `page(cursor, size)` asks the new address with `file_no=1` and `everything=true`, so its 11 tests keep their meaning. `accessLog_ofAnotherClinicsPatient_is404` uses file number 77, which only the other clinic has, and expects the same body as file number 78, which nobody has, apart from its timestamp.
- [ ] **Step 2: Write the failing tests:**
  - `byDefault_onlyWhatThePatientSees`: rows `VIEW_PROFILE`, `SEARCH_RESULT_SHOWN` and a patient's `PORTAL_VIEW_HISTORY`. Without `everything`: only `VIEW_PROFILE`. With it: all three.
  - `theDefaultList_hasThePatientsLines`: for a patient with portal access, an API registration, an opening, a visit and a staff search; the `at` values of this list equal those of `GET /api/v1/portal/access-log`, in order.
  - `pagesOfTheDefaultList_stepOverSearches`: 12 openings with a search between each two, `size=5`: 5, 5, 2, each opening once.
  - `aDay_isThatDayInCairoAndEarlier`: rows at `2026-12-22T21:59:59Z`, `22:00:00Z` and `2026-12-23T21:59:59.999999Z`, `22:00:00Z`. `day=2026-12-23` returns the first three; `day=2026-12-22` the first one.
  - `aDayTheClockChanges_endsAtItsOwnMidnight` (Review Focus 1): rows at `2026-04-23T21:59:59Z`, `22:00:00Z`, `2026-04-24T20:59:59Z`, `21:00:00Z`. `day=2026-04-23` returns the first one, `day=2026-04-24` the first three.
  - `theCursorGoesOnFromTheDay`: 3 rows on the day, 3 the day after, `size=2` with the day, then only the cursor: the 3 rows of the day, each once.
  - `linkedFiles_areNamedBothWays`: after `POST /patients/{id}/link`, the main file's page has `linked_files: [n]` and no `linked_to`; the emergency file's has `linked_to` and `linked_files: []`. After the undo neither names the other.
  - `badDayOrNumber_is400`: `day=nonsense` and `file_no=abc` `INVALID_PARAMETER`; no `file_no` `MISSING_PARAMETER`; `day=1999-12-31` and `day=3000-01-01` `INVALID_PAGINATION`.
  - `onlyAnAdministrator_reads`: doctor, nurse, receptionist, patient and platform tokens 403, no token 401; an administrator who is also a doctor 200; the administrator of a `PENDING` clinic 403 `FACILITY_NOT_VERIFIED`.
  - `theAnswer_namesNoPatient`: the body holds neither the patient's name nor phone, and the item's fields are only those of `AccessLogEntry`.
- [ ] **Step 3: Add** `GET /api/v1/clinic/access-log` to `AuthorizationCoverageTest`, and the old address to its `doesNotContain`.
- [ ] **Step 4: Run** `ClinicAccessLogIT`. Expected: FAIL, 404 or 403 from the missing address.
- [ ] **Step 5: Implement.** The start is `KeysetCursor.decode(cursor)`, else `new KeysetCursor(day.plusDays(1).atStartOfDay(CAIRO).toOffsetDateTime(), 0)`, else `KeysetCursor.START`. The query is today's `pageAfter` with one more condition: `AND (:everything OR (a.actor_type = 'STAFF' AND a.action IN (:actions)))`.
- [ ] **Step 6: Run** `ClinicAccessLogIT` and `mvn -q -B -Dtest='AuthorizationCoverageTest,ActorStaffTypesIsDisplayOnlyTest' test`. Expected: exit 0.
- [ ] **Step 7: Prove the tests bite.** In separate copies: `atStartOfDay(ZoneOffset.UTC)` fails the two day tests; reading the file with a native query without the clinic fails the 404 test; dropping the new condition fails the first three tests.
- [ ] **Step 8: Measure** a page of the default list for a file with 100,000 searches and portal reads on top of its staff rows, in a table of 500,000. Expected: under 200 ms. If not, a partial index in a new migration, and the spec says so.
- [ ] **Step 9: Regenerate the contract.** Expected diff: the old address gone, the new one added, three fields on `AccessLogPage`, nothing else.
- [ ] **Step 10: Commit** `feat(audit): administrators read a file's log by its number (API)`

### Task 2: The page

**Files:**
- Create: `frontend/src/api/accessLog.ts`, `frontend/src/screens/access/AccessLogPage.tsx`, `frontend/src/screens/access/accessLogPage.test.tsx`
- Modify: `frontend/src/App.tsx`, `frontend/src/screens/staff/StaffLayout.tsx`, `frontend/src/screens/patients/PatientFile.tsx`, `frontend/src/i18n/messages.ts`, `frontend/src/styles/admin.css` (only if the form needs it); menu expectations in `reports.test.tsx` and `patients.test.tsx`

**Interfaces:**
- Consumes: the endpoint of Task 1; `request`, `staffAuth`, `useAuthLost`, `codeOf`, `normalizeDigitsField`, `formatDateTime`, `Byline`, `Tabs`, `PageHead`, `Empty`, `ErrorRetry`, `Skeleton`, `IconEye`, `StaffGate`; the `visit-list`, `visit`, `list-more`, `tabs-bar`, `file-notice` styles; the `role.*` texts.
- Produces:
  - `accessLogApi.page({ fileNo, day?, everything, cursor? }): Promise<FileLog>` with `interface FileLog { fileNo: number; linkedTo: number | null; linkedFiles: number[]; items: AccessLine[]; nextCursor: string | null }` and `interface AccessLine { at: string; byPatient: boolean; name: string | null; roles: string[]; action: string }`
  - route `/staff/access?file=12&day=2026-12-23&show=all` behind `StaffGate allow={['ADMIN']}`, live builds too.

Message keys: `accessLog.nav`, `.title`, `.intro`, `.file`, `.day`, `.submit`, `.badNumber`, `.tabs`, `.tab.changed`, `.tab.all`, `.heading`, `.linkedFile`, `.linkedTo`, `.showFile`, `.notFound`, `.empty`, `.emptyDay`, `.more`, `.noName`, `.patient`, `.footer`, `.action.<ACTION>` (20), and `patients.file.whoOpened`.

- [ ] **Step 1: Write the failing tests** in `accessLogPage.test.tsx`, with `openAs` from `patients/testKit.tsx`:
  - `the menu`: an administrator sees Reports, Access log, Staff in that order; an administrator who is a doctor also has Patients first; a doctor doesn't see it, and `/staff/access` sends them to Patients; a clinic in review doesn't show it.
  - `asks for a number first`: `/staff/access` shows the form, no list, no tabs, and sends no request.
  - `Show reads the log and puts the search in the address`: file 12 and a day; the request is `file_no=12&day=2026-12-23&everything=false`; the heading "File 12" shows; a reload at that address shows the same.
  - `a line shows when, who, which job and what`, for each action and job in `en` and `ar`: `2026-12-22T23:30:00Z` reads "23 December 2026 at 01:30"; the name stands in a `<bdi>`; a patient's line reads "The patient, in the portal"; no name reads "A staff member".
  - `Everything asks for the rest`: the tab sends `everything=true`, keeps the number and the day.
  - `Arabic digits and spaces find the file` (Review Focus 3): `١٢ ` sends `file_no=12`.
  - `a missing or bad number says so`: empty, `abc`, `0`, and 19 digits show `.badNumber` tied to the field, and send nothing.
  - `a hand-edited address` (Review Focus 4): `?file=abc` shows the empty form and sends nothing; `?file=12&day=nonsense` asks for file 12 without a day.
  - `a late answer never lands under another number` (Review Focus 2).
  - `linked files lead to each other`: both notices, and "Show file 30" opens file 30 and keeps the day and the tab.
  - `no such file, empty and failed read differently`: 404 the not-found text, an empty list its text, with a day the other text, a 500 the error with "Try again" that brings the lines.
  - `Show earlier adds the next page and moves focus to its first line`, sends the cursor, and the button goes on the last page; `a failed Show earlier keeps the lines`; `two quick taps ask once`.
  - `an unknown action or job still shows the line` (Review Focus 5).
  - `the patient's file links here` only for an administrator: `/staff/access?file=12`.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/access`. Expected: FAIL, no such page.
- [ ] **Step 3: Implement.** The address is the state: the form writes it, and the list, keyed by it, reads from it with `ReportsPage`'s load states. The day is taken only when it matches `^\d{4}-\d{2}-\d{2}$` and is a real date.
- [ ] **Step 4: Run** the same command, `npm test`, then `npm run typecheck`. Expected: exit 0.
- [ ] **Step 5: Look at it** in a real browser against the real backend, with made-up staff, an emergency file and more than one page of lines: Arabic and English, 1280 px and 390 px wide. Expected: both directions read correctly, the top bar scrolls on the phone, no sideways scroll of the page, no CSP message in the console.
- [ ] **Step 6: Commit** `feat(staff): the administrator's access log page`

### Task 3: Documents, checks and the pull request

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (the administrator's row in §6, AUD-R11, and the screens line), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (the A9 row links this plan; decision **D23**: administrators read a file's log by its number, with staff names and no patient name; D22's note that there is no screen goes), `docs/superpowers/specs/2026-12-24-patient-access-log-design.md` (its known limit about the missing page points to the new spec)

- [ ] **Step 1: Update the documents** and commit `docs: the administrator's access log has a page`.
- [ ] **Step 2: Run the full suites**, side by side: `mvn -q verify`; and `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: exit 0 for both.
- [ ] **Step 3: Fresh review.** A fresh reviewer agent on the most capable model reviews the whole range with `requesting-code-review/code-reviewer.md` and the Review Focus above. Critical and Important findings are fixed test-first, then Step 2 again.
- [ ] **Step 4: Push once** and open a draft pull request from `.github/pull_request_template.md`. It says why the contract changed, and its "Fresh review" section lists every finding. Report to the owner. It stays a draft until they ask.
