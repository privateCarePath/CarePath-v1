# Who opened my record: design

Approved by the owner on 2026-12-24 ("Approve design"), with searches left out.

Roadmap phase A9, first piece. It covers the checklist rows `GET /api/v1/portal/access-log` and AUD-R8.

## Why

Every time clinic staff open or change a patient's file, CarePath-v1 records it. The clinic's
administrator can read that record through the API. The patient can't read it at all. The old app had a
page for it, and the portal design (2026-12-19) left it for later.

## Goals

- A patient sees when their record was opened or changed, at which clinic, and by what kind of staff.
- The page never says "nobody" when the truth is "we couldn't load it" or "we left something out".
- It never gives away a visit the doctor hid from the patient.

## Non-goals

- The name of the staff member, or a reason. No reason is recorded.
- Blocking a person or a clinic, or reporting a line. The patient asks the clinic.
- A filter by date or clinic, or a download. The old API took dates, but its page never used them.
- A page for the clinic's administrator. That is a separate piece.

## What the patient sees

A second item in the portal's top bar, at `/portal/access`:

```
CarePath   Home   Who opened my record                  AR  Sign out

Who opened my record
Staff who opened or changed your file at the clinics linked to your
account now. Newest first.

  23 December 2026, 01:30    Nile Clinic · Doctor
  Opened or changed your visits
  ------------------------------------------------
  23 December 2026, 01:12    Nile Clinic · Receptionist
  Changed your details
  ------------------------------------------------
  23 December 2026, 01:10    Nile Clinic · Receptionist
  Opened your file

  [ Show earlier ]

This page shows the job, not the name, and no reason is recorded.
Searches where your name came up, and your own visits to the portal,
aren't listed. If something looks wrong, ask the clinic.
```

| Text | Arabic | English |
|---|---|---|
| Title and top bar | مين فتح ملفي | Who opened my record |
| Intro | الموظفين اللي فتحوا ملفك أو غيّروا فيه في العيادات المربوطة بحسابك دلوقتي. الأحدث الأول. | Staff who opened or changed your file at the clinics linked to your account now. Newest first. |
| `REGISTERED` | تسجيلك في العيادة | Registered you at the clinic |
| `FILE` | فتح ملفك | Opened your file |
| `DETAILS` | تعديل بياناتك | Changed your details |
| `VISITS` | فتح زياراتك أو تعديلها | Opened or changed your visits |
| `FILES_LINKED` | ربط ملف طوارئ بملفك أو فك ربطه | Linked an emergency file to yours, or undid it |
| `PORTAL_ACCESS` | تفعيل دخولك للبوابة أو إلغاؤه | Gave or removed your portal access |
| No job recorded | موظف في العيادة | A staff member |
| More | اعرض الأقدم | Show earlier |
| Empty | مفيش حاجة تتعرض. الصفحة دي بتعرض العيادات المربوطة بحسابك دلوقتي بس. | Nothing to show. This page covers only the clinics linked to your account now. |
| Footer | الصفحة بتعرض الوظيفة مش الاسم، والسبب مش بيتسجل. عمليات البحث اللي اسمك ظهر فيها، ودخولك إنت على البوابة، مش معروضين هنا. لو فيه حاجة مش مظبوطة، اسأل العيادة. | This page shows the job, not the name, and no reason is recorded. Searches where your name came up, and your own visits to the portal, aren't listed. If something looks wrong, ask the clinic. |

Job names use the words the staff screens already have.

## Approaches considered

1. **Every recorded action, with its own name** (the old app). The least work and the most detail. But
   "recorded a visit" on a day with no visit in the portal tells the patient that one was hidden.
2. **Actions in six plain groups (chosen).** Reading, recording, correcting and withdrawing a visit
   are all "Opened or changed your visits". The server does the grouping, so the exact action never
   reaches the browser. The patient loses some detail.
3. **Exact actions, minus the ones about hidden visits.** The most precise, but a log row doesn't say
   which visit it was about. It needs a new column, can't be filled in for old rows (the log can't be
   edited), and would mean leaving real accesses out without telling the patient.

## Rules

- **PAL-1 Who.** Only the signed-in patient. The account comes from the token. Staff and platform
  tokens are refused.
- **PAL-2 Which files.** The files linked to the account now, plus emergency files linked to those at
  the same clinic: the same scope as the portal's visits. It is read again on every request, so a clinic
  that removed access is gone from the next one. A suspended clinic stays, as its visits do.
- **PAL-3 No other clinic.** The log is never searched by person. That would show clinics that aren't
  linked to the account.
- **PAL-4 Whole history.** Lines from before the patient had portal access are included.
- **PAL-5 What a line holds.** Time, clinic name, jobs, group. No staff name, no user, file or log id,
  and no exact action.
- **PAL-6 Groups.**

  | Group | Recorded actions |
  |---|---|
  | `REGISTERED` | `REGISTER_PATIENT` |
  | `FILE` | `VIEW_PROFILE` |
  | `DETAILS` | `UPDATE_PATIENT`, `PATIENT_ID_ADDED` |
  | `VISITS` | `VIEW_VISIT_HISTORY`, `CREATE_VISIT`, `AMEND_VISIT`, `VOID_VISIT`, `DISPUTE_LIST_VIEWED`, `CLINIC_ANSWERED_DISPUTE` |
  | `FILES_LINKED` | `PATIENT_FILES_LINKED`, `PATIENT_FILES_UNLINKED` |
  | `PORTAL_ACCESS` | `LINK_PATIENT_ACCOUNT`, `UNLINK_PATIENT_ACCOUNT` |
  | left out | `SEARCH_RESULT_SHOWN`, and everything the patient did |

  The grouping is a `switch` over `AuditAction` with no default, so a new action doesn't compile until
  someone decides where it goes.
- **PAL-7 Searches are left out, and the page says so.** One search for a common name writes a line for
  every patient it shows, and those lines would bury the real openings.
- **PAL-8 One action, one line.** Some actions write a row on the main file and on its emergency file.
  The second is left out when the main file has a row with the same time, user and action. Both rows
  come from one transaction, so their times are equal. Linking and its undo come from the main file
  only: an emergency file that was first linked to the wrong patient keeps the rows of that link, and
  they aren't about this patient.
- **PAL-9 Reading it isn't logged,** as for the administrator (AUD-R11).
- **PAL-10 Honest failures.** A failed load shows an error with "try again", never the empty text. If
  "Show earlier" fails, the lines already shown stay.

## API

`GET /api/v1/portal/access-log?cursor=&size=`, patients only. `size` is 1 to 100, 25 by default;
anything else is `INVALID_PAGINATION`, as is a broken cursor.

```json
{
  "items": [
    { "at": "2026-12-22T23:30:00Z", "clinic": "Nile Clinic", "roles": ["DOCTOR"], "activity": "VISITS" }
  ],
  "next_cursor": null
}
```

## My calls

- **Limit:** it spends from the same 30 a minute as the portal's visits, with the same message. No new
  setting or error code.
- **Database:** no migration. One query takes each file's newest lines through the index that exists
  (`ix_access_log_patient`), then merges them. A patient can fill their own file with portal reads,
  which the query has to step over, so I measure it with 100,000 such rows. If a page takes over 200 ms,
  a small index is added in a new migration.
- **Paging** uses the cursor the administrator's log has, encrypted and tied to the account (the owner's
  choice, 2026-12-24): the plain one holds the log row's id (PAL-5). The key comes from `JWT_SECRET`.
- **One pull request,** backend and page together.

## Known limits

- An administrator's "Opened or changed your visits" can mean a withdrawn visit. If that visit was
  hidden, the patient sees the line and no visit. The line doesn't say that one exists.
- If a doctor links an emergency file to the wrong patient, that patient sees its lines until the link
  is undone. The same is already true of its visits.
- If the server's `JWT_SECRET` is changed while the page is open, "Show earlier" keeps failing until the
  page is reloaded. The lines already shown stay.
- The page says "ask the clinic". The administrator looks up who it was on their own page, built next:
  [`2026-12-24-admin-access-log-design.md`](2026-12-24-admin-access-log-design.md).

## Tests

Written first, each failing before its code.

- **Backend, against a real database:** another patient's lines, an unlinked clinic, and the same
  person's file at a clinic that isn't linked never show; an emergency file's lines do, once each; lines
  from before the account show; the patient's own reads and searches don't; pages neither skip nor
  repeat a line, also when times are equal; no action name, staff name or id in the response; reading
  writes no row; staff and platform tokens are refused; the limit.
- **Hidden visit:** recording, correcting and withdrawing one gives the same line as reading the history.
- **Page:** each group and job in both languages; empty, failed, "show earlier" and its failure.
- **In a browser:** Arabic and English, phone and desktop, both directions.
- `AuthorizationCoverageTest` names the endpoint, and `docs/api/contract.txt` is regenerated.
- The checklist rows, the roadmap's A9 row and the portal design's note about this page are updated.
