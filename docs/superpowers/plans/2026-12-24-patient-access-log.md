# Who opened my record: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A signed-in patient sees when clinic staff opened or changed their record, at which clinic and in what job.

**Architecture:** One query reads the staff rows of `access_log` for the files the account reads now, newest first, a page at a time. `PatientActivity` turns each recorded action into one of six groups on the server, so the exact action never leaves it. One new endpoint, one new page. No table, no migration.

**Tech Stack:** Java 21, Spring Boot 3.5, Postgres 16; React 18 + TypeScript + Vitest. Nothing new.

**Spec:** `docs/superpowers/specs/2026-12-24-patient-access-log-design.md` (approved by the owner on 2026-12-24, with searches left out)

## Global Constraints

- Only the signed-in patient, for the account in the token. Staff and platform tokens: 403. Named in `AuthorizationCoverageTest`.
- The response holds time, clinic name, jobs and group. No staff name, no user, file or log id as a field, no exact action, no national ID.
- Scope: the account's active links, plus files whose `main_patient_id` is a linked file at the same clinic. Never by `person_id`.
- Reading it writes no `access_log` row.
- It spends from the visits' allowance (`portal-visits-account`, 30 a minute, `PORTAL_VISITS_RATE_LIMITED`), before a database connection is taken.
- `size` 1 to 100, 25 by default; anything else, or a broken cursor, is `INVALID_PAGINATION`.
- Screen copy word for word from the spec's table, in both `ar` and `en`. CSP `'self'` only.
- The contract file is generated: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`, never by hand.
- Commit trailer lines as in the branch's last commit. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **A clinic removes access between the first page and "Show earlier":** the next page leaves that clinic out and is not an error. Test in Task 1.
2. **Staff open the file while the patient is paging:** the next page repeats nothing and skips nothing. Test in Task 1.
3. **A double tap on "Show earlier":** one request, each line once. Test in Task 2.
4. **The 15-minute sign-in ran out before the tap:** the next page still comes, after a silent refresh. Test in Task 2.
5. **A page opened before an update meets a group or job it doesn't know:** the line still shows its time and clinic, and nothing breaks. Test in Task 2.

---

### Task 1: The patient's log (API)

**Files:**
- Create: `src/main/java/com/carepath/audit/PatientActivity.java`, `src/main/java/com/carepath/repository/PortalAccessLogRepository.java`, `src/main/java/com/carepath/portal/{PortalAccessRow,PortalAccessLogService}.java`, `src/main/java/com/carepath/web/dto/{PortalAccessLogPage,PortalAccessEntry}.java`
- Modify: `web/PortalController.java`; `security/RateLimitPolicy.java` (the endpoint in the comment's table); `docs/api/contract.txt` (generated)
- Test: create `src/test/java/com/carepath/audit/PatientActivityTest.java`, `src/test/java/com/carepath/web/PortalAccessLogIT.java`; modify `portal/PortalVisitRateLimitTest.java`, `security/AuthorizationCoverageTest.java`, `audit/ActorStaffTypesIsDisplayOnlyTest.java` (`repository/PortalAccessLogRepository.java` joins `ALLOWED`)

**Interfaces:**
- Consumes: `KeysetCursor` (`START`, `decode`, `encode`), `PortalVisitService.spendOneRead(long)` (package-private, so the service lives in `portal`), `StaffType`.
- Produces:
  - `enum PatientActivity { REGISTERED, FILE, DETAILS, VISITS, FILES_LINKED, PORTAL_ACCESS }` with `static Optional<PatientActivity> of(AuditAction action)` and `static Set<String> shownActions()` (names of the actions `of` doesn't leave empty).
  - `PortalAccessLogRepository.findPage(long accountId, Collection<String> actions, OffsetDateTime at, long id, int limit): List<PortalAccessRow>`; `PortalAccessRow` has `getId()`, `getAt(): Instant`, `getClinic()`, `getStaffTypes()`, `getAction()`.
  - `PortalAccessLogService.page(long accountId, String cursor, Integer size): PortalAccessLogPage`
  - `record PortalAccessLogPage(List<PortalAccessEntry> items, String nextCursor)`, `nextCursor` left out when null as in `AccessLogPage`; `record PortalAccessEntry(OffsetDateTime at, String clinic, List<StaffType> roles, PatientActivity activity)`.
  - `GET /api/v1/portal/access-log?cursor=&size=` → 200 `{"items":[{"at","clinic","roles","activity"}],"next_cursor"}`

- [ ] **Step 1: Write the failing test** `PatientActivityTest`:
  - `eachActionHasItsGroup`: the whole table of PAL-6, one assertion per action.
  - `searchesAndThePatientsOwnActions_areLeftOut`: `of` is empty for `SEARCH_RESULT_SHOWN`, `PORTAL_VIEW_HISTORY`, `PORTAL_EXPORT_HISTORY`, `PORTAL_VIEW_VISIT`, `PATIENT_REVIEW_CONFIRMED`, `PATIENT_REVIEW_DISPUTED`; `shownActions()` has 14 names and none of these.
- [ ] **Step 2: Write the failing tests** in `PortalAccessLogIT`. Set up as in `PortalLinkedFileIT`; rows that need a chosen time are inserted by SQL as in `PatientAccessLogIT.row`. Registering a patient leaves a `REGISTERED` line, so tests that count lines insert their patient by SQL (`PatientFixtures.insert`).
  - `aLine_hasTimeClinicJobsAndGroup_andNothingElse`: doctor "Dr Hany" with `DOCTOR,NURSE`, `VIEW_PROFILE`. The item's field names are exactly `at`, `clinic`, `roles`, `activity`; roles `["DOCTOR","NURSE"]`; activity `FILE`; the body contains neither "Hany" nor "VIEW_PROFILE".
  - `noJobRecorded_isAnEmptyList`: `actor_staff_types` null gives `roles: []`.
  - `aHiddenVisit_looksLikeReadingTheHistory`: with `patient_visible: false`, the doctor records and corrects it and the admin voids it, all through the API. Without `at`, the record and correct lines equal the line that `GET /patients/{id}/visits` leaves. The admin's differs only in `roles`.
  - `linesFromBeforeTheAccount_show`: rows older than the account and its link are in the page.
  - `onlyLinkedFiles_show`: another patient's rows at the same clinic, an unlinked clinic's, and the same person's file at a clinic that was never linked are all absent.
  - `aSuspendedClinic_stays`: `verification_status = 'SUSPENDED'`, lines still there.
  - `anEmergencyFile_showsOnce`: its rows show once it is linked; one history read afterwards adds one line, not two, and the link itself is one line; a row that only the emergency file has stays; after the undo its own rows are gone.
  - `searchesAndOwnReads_areLeftOut`: a staff search that finds the patient, the patient's list, visit, PDF and confirm add no line.
  - `pagesHaveNoGapAndNoRepeat`: 31 rows over two linked clinics, three of them at one instant on a page border, `size=10`: sizes 10, 10, 10, 1, in order of time then id, no `next_cursor` on the last.
  - `aNewLineBetweenPages_changesNothingBelow` (Review Focus 2): page 1, a new row, page 2: together exactly the first rows, each once.
  - `accessRemovedBetweenPages_leavesThatClinicOut` (Review Focus 1): page 1, `portal.remove(...)`, page 2 with the old cursor: 200, and no line of that clinic.
  - `badPaging_is400`: size 0, size 101, cursor `not*base64`: `INVALID_PAGINATION`. Default size 25 with 30 rows.
  - `readingIt_writesNoRow`: the count of `access_log` is the same before and after.
  - `noLinkedClinic_isAnEmptyPage`: 200, `items` empty.
  - `staffAndOperators_areRefused`: staff and platform tokens 403, no token 401.
- [ ] **Step 3: Extend** `PortalVisitRateLimitTest`: `new PortalAccessLogService(repository, service).page(9, null, null)` with the allowance spent throws `PORTAL_VISITS_RATE_LIMITED`, and the repository mock has no interactions. Add the endpoint to `AuthorizationCoverageTest` and the repository to `ALLOWED`.
- [ ] **Step 4: Run** `mvn -q -B -Dtest='PatientActivityTest,PortalVisitRateLimitTest' test`. Expected: compile errors, the classes don't exist.
- [ ] **Step 5: Implement.** `PatientActivity.of` is a `switch` expression over `AuditAction` without `default`. The service spends one read first, holds no transaction, asks for `size + 1` rows, and starts from `KeysetCursor.START`. Jobs that aren't a `StaffType` are dropped. The query (tried on 2026-12-24 with 100,000 of the patient's own reads on top of the staff rows, 500,000 rows in all: 21 ms with the existing index, so no migration):

```sql
SELECT e.id AS "id", e.at AS "at", f.name AS "clinic", e.staff_types AS "staffTypes", e.action AS "action"
FROM patient_account_link l
JOIN patient p ON p.id = l.patient_id AND p.facility_id = l.facility_id
JOIN patient h ON h.facility_id = p.facility_id AND (h.id = p.id OR h.main_patient_id = p.id)
JOIN facility f ON f.id = p.facility_id
CROSS JOIN LATERAL (
    SELECT a.id, a."timestamp" AS at, a.actor_staff_types AS staff_types, a.action
    FROM access_log a
    WHERE a.patient_id = h.id AND a.facility_id = h.facility_id
      AND a.actor_type = 'STAFF' AND a.action IN (:actions)
      AND (a."timestamp", a.id) < (:at, :id)
      AND (h.id = p.id OR NOT EXISTS (
          SELECT 1 FROM access_log m
          WHERE m.patient_id = p.id AND m.facility_id = p.facility_id
            AND m."timestamp" = a."timestamp" AND m.user_id = a.user_id AND m.action = a.action))
    ORDER BY a."timestamp" DESC, a.id DESC
    LIMIT :limit) e
WHERE l.patient_account_id = :accountId AND l.unlinked_at IS NULL
ORDER BY e.at DESC, e.id DESC
LIMIT :limit
```

- [ ] **Step 6: Run** the command of Step 4 and `PortalAccessLogIT`. Expected: exit 0.
- [ ] **Step 7: Prove the two privacy tests bite.** Drop `l.unlinked_at IS NULL`, run `PortalAccessLogIT`: `onlyLinkedFiles_show` and `accessRemovedBetweenPages_leavesThatClinicOut` fail. Put it back. Map `CREATE_VISIT` to `FILE`, run again: `aHiddenVisit_looksLikeReadingTheHistory` fails. Put it back.
- [ ] **Step 8: Regenerate the contract.** Expected diff: the new endpoint, its two schemas and the enum, nothing else.
- [ ] **Step 9: Commit** `feat(portal): patients read who opened their record (API)`

### Task 2: The page

**Files:**
- Create: `frontend/src/screens/portal/PortalAccessLog.tsx`, `frontend/src/screens/portal/accessLog.test.tsx`
- Modify: `frontend/src/api/portal.ts`, `frontend/src/App.tsx`, `frontend/src/screens/portal/PortalLayout.tsx`, `frontend/src/components/admin/Icons.tsx` (`IconEye`), `frontend/src/i18n/messages.ts`, `frontend/src/styles/admin.css` (only if the page needs it)

**Interfaces:**
- Consumes: the endpoint of Task 1; `guard`, `readErrorKey`, `Byline`, `formatDateTime`, `PageHead`, `Empty`, `ErrorRetry`, `Skeleton`, the `visit-list`, `visit` and `list-more` styles, the `role.ADMIN|DOCTOR|NURSE|RECEPTIONIST` texts.
- Produces:
  - `portalApi.accessLog(cursor?: string): Promise<{ items: PortalAccess[]; nextCursor: string | null }>` with `interface PortalAccess { at: string; clinic: string; roles: string[]; activity: string }`
  - route `/portal/access`, inside `PortalLayout`, live builds too.

Message keys: `portal.access.title` (also the top bar), `.intro`, `.activity.REGISTERED|FILE|DETAILS|VISITS|FILES_LINKED|PORTAL_ACCESS`, `.noRole`, `.more`, `.empty`, `.footer`. The copy is the spec's table.

- [ ] **Step 1: Write the failing tests** in `accessLog.test.tsx`, set up as in `visits.test.tsx`:
  - `opens from the top bar`: on `/portal`, the link "Who opened my record" leads to `/portal/access` and only it is then `aria-current="page"`.
  - `a line shows when, where, which job and what`, for each group and each job, in `en` and `ar`: `2026-12-22T23:30:00Z` reads "23 December 2026 at 01:30"; the clinic stands in a `<bdi>`; two jobs read "Doctor, Nurse" and "طبيب، ممرض".
  - `no job recorded reads "A staff member"`.
  - `an unknown group or job still shows the line` (Review Focus 5): `activity: 'NEW_ONE'`, `roles: ['PORTER']`: time and clinic show, "A staff member", no raw code on the page.
  - `says what it leaves out`: the intro and footer show with lines and also when the list is empty.
  - `empty shows the empty text, a failure never does`: a 500 shows the error with "Try again" and not "Nothing to show"; the retry brings the lines. `PORTAL_VISITS_RATE_LIMITED` shows its own message.
  - `Show earlier adds the next page and moves focus to its first line`, sends the cursor, and the button goes on the last page.
  - `a failed Show earlier keeps the lines`, and its retry asks for the same cursor.
  - `two quick taps ask once` (Review Focus 3).
  - `an expired sign-in is renewed` (Review Focus 4): the second page answers 401 once; after the refresh its lines show and the patient is still signed in.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/portal/accessLog.test.tsx`. Expected: FAIL, no such link or page.
- [ ] **Step 3: Implement** with `ReportsPage`'s states (`loading | failed | ready` with `more: idle | loading | failed`). Lines have no id, so the key is their index: the list only grows at its end.
- [ ] **Step 4: Run** the same command, then `npm run typecheck`. Expected: exit 0.
- [ ] **Step 5: Look at it** in a real browser against the real backend, with a patient at two clinics, a hidden visit and an emergency file: Arabic and English, 1280 px and 390 px wide. Expected: right to left and left to right read correctly, the two top-bar items fit or scroll on the phone, no sideways scroll of the page, no CSP message in the console.
- [ ] **Step 6: Commit** `feat(portal): the "Who opened my record" page`

### Task 3: Documents, checks and the pull request

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (`GET /api/v1/portal/access-log` and AUD-R8 ticked with what changed: no `person_id`, groups, no dates; the screens line of §6), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (the A9 row links this plan; decision **D22**: patients see grouped staff actions with the job, not the name, and searches are left out), `docs/superpowers/specs/2026-12-19-portal-design.md` (its two notes about this log point to the new spec)

- [ ] **Step 1: Update the documents** and commit `docs: the patient's access log is ported`.
- [ ] **Step 2: Run the full suites**, side by side: `mvn -q verify`; and `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: exit 0 for both.
- [ ] **Step 3: Push once** and open a draft pull request from `.github/pull_request_template.md`. It says why the contract changed.
- [ ] **Step 4: Fresh review.** A fresh reviewer agent on the most capable model reviews the whole range with `requesting-code-review/code-reviewer.md` and the Review Focus above. Critical and Important findings are fixed test-first, then Step 2 again. Every finding goes in the PR's "Fresh review" section.
- [ ] **Step 5: Push the fixes together** and report to the owner. The PR stays a draft until they ask.
