# Independent review of PRs #42–#46

The reviewers were two AI agents with fresh context on the most capable model available, not people.
Neither had written or seen the code before. Each read only; I sorted their findings, checked each one
against the code, and fixed every Critical and Important finding test-first (a test that failed,
then the fix, then the full suite).

## What was reviewed

- **Range:** `bf2dffc..d22b800` on `main`. That is the merged PRs #42 (login mismatch), #43 (#3),
  #44 (#4, owners set up pending clinics), #45 (#5) and #46 (#6, small usability costs).
- **Backend reviewer:** `src/main`, the migrations, `application.yml` and the backend tests.
- **Frontend reviewer:** `frontend/src` and its tests.
- **Measured against:** the six design documents of those PRs under `docs/superpowers/specs/`.
- **Review focus given to both:**
  - clinic isolation
  - sign-in and sessions
  - the access log
  - no national ID anywhere
  - pending-clinic rules
  - races
  - Arabic and English

## Findings

Grades are by effect on a clinic, a patient or the operator. Where a grade differs from the
reviewer's, the reviewer's grade is in brackets.

| # | Finding | Grade | Outcome |
|---|---------|-------|---------|
| B1 | The platform operator could not sign in or refresh on the deployed database role. V9 had no grants, and the refresh took a row lock the role may not take. | Critical | Fixed: V10 grants and an advisory lock. Test: `PlatformSessionAsAppRoleIT.theOperatorSignsIn_refreshes_andSignsOut`, which runs the app as the deployed role. A one-off run of every integration test as that role found no other gap, and `AppRoleGrantsIT` now guards the whole schema (I3 below). |
| B2 | Editing a patient answered differently for the right national ID, so staff could test guesses at it, unthrottled and unlogged. | Important | Fixed: any national ID in an edit is refused without comparing. Test: `PatientUpdateIT.update_withTheSameNationalId_isRefusedLikeAnyOther`. |
| F1 | A tab showing one clinic could take another clinic's session from the shared refresh cookie, and send its requests there. | Important | Fixed: each tab pins its clinic and, after I1 below, its person. A refresh for another session signs that tab out and leaves the other tab alone. Tests: `staff.test.ts`, "a refresh that answers for another clinic". |
| F2 | Pending-clinic notes said an admin could use the link only after verification, which has been false since #44. | Important | Fixed in Arabic and English. A non-admin invite keeps its note. Tests: `platform.test.tsx` "add clinic: shows the invite link once and says the admin can use it now, before verification"; `staff-admin.test.tsx` "pending clinic: an admin invite says the admin can join now". |
| F6 | The "different person" tick survived edits to the name, mobile or ID, so corrected details skipped the duplicate check and could open a second file for one patient. | Important (Minor) | Fixed: changing who this is clears the warning and the tick. Test: `patients.test.tsx` "editing the details after ticking 'This is a different person' checks the new details again". |
| F3 + B6 | A national ID with other text, direction marks or a slash in the search box went into the search URL and the proxy logs. Both reviewers found it. | Important (Minor) | Fixed: format characters are stripped, the screen refuses a name search holding 10 or more digits, and the backend refuses it too. Tests: `patients.test.tsx` "a national ID wrapped in direction marks…" and "a name search with an ID or phone number in it…"; `PatientFindIT.search_nameHoldingALongNumber_isRefused`. |
| F7 + B3 | Tabs opened together refreshed with one cookie at once, which the server treats as theft, so it ended every session. Both reviewers found it. | Important (Minor) | Fixed: staff and operator refreshes wait on a lock shared by all tabs. Tests: `staff.test.ts` and `platform.test.ts`, "…waits for the lock every tab shares…". |
| F4 | A clinic status change mid-session leaves a stale banner and generic errors. Remove is shown on a pending clinic. | Minor | Deferred |
| F5 | An extra `VIEW_PROFILE` access-log row after registering. | Minor | Deferred |
| F8 | A network failure during a refresh signs the person out. | Minor | Deferred |
| F9 | Sign-out waits for the network. | Minor | Deferred |
| F10 | The "You" chip is lost after a reload. | Minor | Deferred |
| F11 | `bdi dir=ltr` wraps Arabic interpolations. | Minor | Deferred |
| F12 | A pending clinic's patient URLs redirect to Team. | Minor | Deferred |
| F13 | `clinicAdminApi.revoke` is dead code. | Minor | Deferred |
| B4 | An admin removed a moment earlier can still complete a removal that was waiting on the lock. | Minor | Deferred |
| B5 | A suspected deadlock between removal and invite acceptance. It shows as a 500, and the data stays consistent. | Minor | Deferred |
| B7 | Unicode normalisation can make a name's match key longer than its column, which shows as a generic 409. | Minor | Deferred |
| B8 | Operator sign-out leaves the 15-minute access token valid on the server. | Minor | Deferred |
| B9 | An empty edit writes `UPDATE_PATIENT`. | Minor | Deferred |
| B10 | Search ignores the design's `size` parameter. | Minor | Deferred |

## This PR's own fresh review

A third AI agent with fresh context reviewed this PR as a whole (`d22b800..549980c`): the contract
tool, these fixes and my rulings. It found no Critical issues. It confirmed the B1, B2, F3 + B6, F6
and F7 fixes and the contract tool against every Review Focus item, and found three Important issues.

| # | Finding | Grade | Outcome |
|---|---------|-------|---------|
| I1 | The F1 fix pinned the clinic but not the person. On a shared reception PC, a tab could take the session of someone who signed in later at the same clinic, and the access log would name the wrong person. | Important | Fixed: the tab pins the person too. Test: `staff.test.ts` "is refused when it answers for another person at the same clinic". |
| I2 | The generic error codes the screens branch on (`VALIDATION_ERROR`, `ACCOUNT_LOCKED`, `RATE_LIMITED`…) were literals outside the contract. My earlier ruling that they could not be listed was wrong. | Important | Fixed: one `GenericError` enum, listed in the contract with statuses. Tests: `ApiContractTest.theGenericCodesTheScreensUse_areInTheContract` and `noErrorCodeIsAStringLiteral`. |
| I3 | Nothing in CI catches the next table without the app role's grants, the class of bug behind B1. | Important | Fixed: `AppRoleGrantsIT` checks every table and sequence. Without V10 it names `platform_refresh_token` and its sequence. Also a CLAUDE.md rule and a PR template prompt. |
| M8 | Stale javadoc: it still said the refresh locks the operator row. | Minor | Corrected; it was a false statement in this PR. |
| M9 | This record said every fix named its test. Only B1 did. | Minor | Corrected above. |
| M1–M7, M10–M13 | The contract lists a computed getter as a request field; generic types and some parameter kinds would be described loosely; string-typed enums and success statuses are not pinned; the stability test is in-JVM only; the test-controller filter depends on Maven's layout; no notice explains an F1 sign-out; fullwidth digits; the server trusts the duplicate acknowledgement; a message key's name no longer matches its text. | Minor | Deferred |

## What the reviewers declined to judge, and my ruling

| Item | Ruling |
|------|--------|
| The WhatsApp share carries the invite link | Stands. Sending the link is the share's purpose, and the link is single-use and expires. |
| The last clinic is remembered on shared computers | Stands. Approved in #6; it holds only the clinic's name and address. |
| Name and mobile in the search query string | Stands, as the design chose. The national ID is now kept out (F3 + B6). |
| The refresh body's field name differs from the design text | Stands. `docs/api/contract.txt` now records the real name. |
| 30–45 minutes idle for staff | Stands. The idle window counts from when the access token lapses (#6). |
| Two staff editing one patient: last write wins | Stands for now. A version check is worth adding later. |
| A verification shows on the next click | Stands, as designed. |
| PENDING clinics in public search | Stands. This was an approved cost in #44. |
| Cancelling and reissuing an invite are two requests | Stands. A failure leaves the old invite cancelled, and the admin retries. |
| StrictMode runs effects twice | Stands. Development only. |
| Staff can page through their own clinic's patients by name | Stands. It's within their role, and every row is logged. |
| A PENDING owner's co-admins join early | Stands, as designed. The copy now says so (F2). |
| Expired invites revived on verification | Stands. The design's goal is no dead links. |
| Licence values made only of dashes block each other | Stands. Only the operator types them. |
| A REJECTED or SUSPENDED clinic can be re-invited | Stands. Acceptance is refused anyway. |
| `first_admin_status` stays JOINED after removal | Stands. The design doesn't define it. |
| No purge job for operator refresh tokens | Stands. About 30 rows per operator a day. |
| The access-log keyset could skip a long transaction's row | Stands. Theoretical at this scale. |
| HEAD and OPTIONS denied for pending clinics | Stands. It fails closed. |
| `verifyAtClinic` would reveal another clinic's patient once wired | Stands. Nothing calls it today; redesign it before wiring. |

## How it was tested

- **Each fix:** a test that failed first, for the reason the finding gave. Its name is in the
  tables above.
- **Backend:** `mvn -q verify`, all green.
- **Frontend:**
  ```
  cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock
  ```
  All green.
- **New screen copy:** rendered in Arabic (right to left) and English (left to right) with the built
  stylesheet, in the markup it appears in.
