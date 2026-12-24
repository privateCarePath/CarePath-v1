# Who opened a file: design

Approved by the owner on 2026-12-24 ("Approve design").

Roadmap phase A9, second piece. It gives the administrator's access log (checklist §6) its page.

## Why

The patient's page "Who opened my record" ends with "if something looks wrong, ask the clinic". The
clinic has nothing to answer from. The server can list one file's log, with staff names, but only by an
internal id that no screen shows an administrator.

The case it is built for: a patient says "a receptionist opened my file on 23 December at 01:12", and
the administrator finds out who that was.

## Goals

- An administrator finds, from a file number and a day, which staff member did what in a file.
- The default list has the same lines as the patient's page has for that file, so the two can be compared.
- An administrator who isn't clinical staff can use it. It opens no patient record to them (SEC-R5).

## Non-goals

- A patient search for administrators, or a patient's name on the page.
- A list by staff member, a download, or alerts about unusual openings.
- A reason for each opening. None is recorded.

## What the administrator sees

A new item in the top bar after Reports, at `/staff/access`:

```
Who opened a file
Which staff opened or changed a patient's file at this clinic. Newest first.

File number [ 12 ]   That day and earlier (optional) [ 23/12/2026 ]   [ Show ]

[ Opened or changed ]  [ Everything ]

File 12
Emergency file 30 is linked to this file. The patient sees both together.   Show file 30

  23 December 2026 at 01:30   Dr Hany · Doctor
  Recorded a visit
  ------------------------------------------------
  23 December 2026 at 01:12   Mona Adel · Receptionist
  Changed the details

  [ Show earlier ]

These lines can't be changed or deleted. No reason is recorded, and reading this page isn't logged.
```

The file number, the day and the tab are in the page's address, so a reload and the back button keep
them. A patient's file has a link "Who opened this file" for an administrator who is also clinical staff.

| Text | Arabic | English |
|---|---|---|
| Top bar | سجل الفتح | Access log |
| Title | مين فتح الملف | Who opened a file |
| Intro | مين من الموظفين فتح ملف مريض أو غيّر فيه في العيادة دي. الأحدث الأول. | Which staff opened or changed a patient's file at this clinic. Newest first. |
| File number | رقم الملف | File number |
| Day | اليوم ده وقبله (اختياري) | That day and earlier (optional) |
| Button | اعرض | Show |
| No or bad number | اكتب رقم الملف بالأرقام. | Enter the file number in digits. |
| Tabs' name | أنهي سطور | Which lines |
| First tab | فتح أو تعديل | Opened or changed |
| Second tab | الكل | Everything |
| Heading | ملف {n} | File {n} |
| Linked emergency file | ملف الطوارئ {n} مربوط بالملف ده. المريض بيشوف الاتنين مع بعض. | Emergency file {n} is linked to this file. The patient sees both together. |
| Linked to a main file | الملف ده مربوط بملف {n}. المريض بيشوف الاتنين مع بعض. | This file is linked to file {n}. The patient sees both together. |
| Link to the other log | اعرض ملف {n} | Show file {n} |
| No such file | مفيش ملف بالرقم ده في العيادة. | No file with this number at this clinic. |
| Empty | مفيش حاجة تتعرض للملف ده. | Nothing to show for this file. |
| Empty, with a day | مفيش حاجة في اليوم ده أو قبله. | Nothing on that day or before it. |
| More | اعرض الأقدم | Show earlier |
| Staff member without a name | موظف في العيادة | A staff member |
| The patient | المريض، من البوابة | The patient, in the portal |
| Footer | السطور دي محدش يقدر يغيّرها أو يمسحها. السبب مش بيتسجل، وفتح الصفحة دي مش بيتسجل. | These lines can't be changed or deleted. No reason is recorded, and reading this page isn't logged. |
| On the patient's file | مين فتح الملف ده | Who opened this file |

| Recorded action | Arabic | English |
|---|---|---|
| `REGISTER_PATIENT` | تسجيل المريض | Registered the patient |
| `VIEW_PROFILE` | فتح الملف | Opened the file |
| `UPDATE_PATIENT` | تعديل البيانات | Changed the details |
| `PATIENT_ID_ADDED` | إضافة إثبات الشخصية | Added the ID |
| `VIEW_VISIT_HISTORY` | فتح الزيارات | Opened the visits |
| `CREATE_VISIT` | تسجيل زيارة | Recorded a visit |
| `AMEND_VISIT` | تصحيح زيارة | Corrected a visit |
| `VOID_VISIT` | سحب زيارة | Withdrew a visit |
| `DISPUTE_LIST_VIEWED` | فتح بلاغ المريض | Opened the patient's report |
| `CLINIC_ANSWERED_DISPUTE` | الرد على بلاغ المريض | Answered the patient's report |
| `PATIENT_FILES_LINKED` | ربط الملف بملف تاني | Linked the file to another file |
| `PATIENT_FILES_UNLINKED` | فك ربط الملف من ملف تاني | Undid the link to another file |
| `LINK_PATIENT_ACCOUNT` | تفعيل دخول المريض للبوابة | Gave the patient portal access |
| `UNLINK_PATIENT_ACCOUNT` | إلغاء دخول المريض للبوابة | Removed the patient's portal access |
| `SEARCH_RESULT_SHOWN` | المريض ظهر في بحث أو قايمة | The patient came up in a search or a list |
| `PORTAL_VIEW_HISTORY` | فتح قايمة زياراته | Opened their list of visits |
| `PORTAL_EXPORT_HISTORY` | تنزيل زياراته | Downloaded their visits |
| `PORTAL_VIEW_VISIT` | فتح زيارة | Opened a visit |
| `PATIENT_REVIEW_CONFIRMED` | تأكيد زيارة | Confirmed a visit |
| `PATIENT_REVIEW_DISPUTED` | التبليغ عن زيارة | Reported a visit |

Job names use the words the staff screens already have.

## Approaches considered

1. **By file number (chosen).** Keeps administrators out of patient records, and matches Reports. A
   mistyped number shows another file's log, so the page repeats the number above the list.
2. **Search by patient name.** Easier, but it gives administrators the patient search they were
   deliberately denied (SEC-R5).
3. **Only a link on the patient's file.** The least work, but an administrator who isn't clinical staff
   could never reach it.

## Rules

- **AAL-1 Who.** Administrators of a verified clinic. Doctors, nurses and reception without that role,
  patients and platform operators are refused.
- **AAL-2 Which file.** By its number at the administrator's own clinic. A number that only another
  clinic has answers the same 404 as one nobody has.
- **AAL-3 What a line holds.** Time, staff name, the jobs held at that time, and the exact action. The
  patient's own lines name nobody. No patient name, visit, diagnosis, notes or national ID.
- **AAL-4 Two lists.** "Opened or changed" holds the staff actions that `PatientActivity` gives a group,
  so it always matches the patient's page. "Everything" adds searches and what the patient did.
- **AAL-5 A day.** A day in Cairo time shows that whole day and everything earlier. It only sets where
  the list starts.
- **AAL-6 Linked files.** Each file has its own list. The page names the files linked to it, or the main
  file it is linked to, and leads to their lists.
- **AAL-7 Reading it isn't logged,** as before (AUD-R11), and the page says so.
- **AAL-8 Honest failures.** A failed load shows an error with "try again", never the empty text. If
  "Show earlier" fails, the lines already shown stay.

## API

`GET /api/v1/clinic/access-log?file_no=12&day=2026-12-23&everything=false&cursor=&size=`, administrators
only.

```json
{
  "file_no": 12,
  "linked_to": null,
  "linked_files": [30],
  "items": [
    { "at": "2026-12-22T23:30:00Z", "actor_type": "STAFF", "action": "CREATE_VISIT",
      "actor_name": "Dr Hany", "actor_staff_types": "DOCTOR" }
  ],
  "next_cursor": null
}
```

- `file_no` is required. No such file is 404 `PATIENT_NOT_FOUND`.
- `size` is 1 to 100, 25 by default; anything else is `INVALID_PAGINATION`, as is a broken cursor or a
  day outside the years 2000 to 2999.
- With a cursor, `day` is ignored: the cursor already says where to go on.
- It replaces `GET /api/v1/patients/{id}/access-log`, which no screen calls.

## My calls

- **No migration.** The query uses the index the log has (`ix_access_log_patient`).
- **Line shape unchanged:** `AccessLogEntry` stays as it is; the page around it gains the file numbers.
- **One pull request,** backend and page together.
- **Nine digits at most in the file number box** (found while building). A national ID or a mobile typed
  there by mistake would otherwise land in the page's address.
- **A half-typed day stops the search** with the browser's own message (found while building), rather
  than showing all days as if none was asked for.

## Known limits

- A mistyped file number shows another file's log. It holds no patient name and nothing clinical.
- On an emergency file's own list, a link that was made to the wrong patient and undone stays visible.
  The patient's page leaves those lines out.
- An administrator can read the lines about their own work, and can't change them.
- The cursor can be decoded and holds the log row's number, as in the clinic's other lists. An
  administrator already sees the exact actions, so only the platform's activity could be guessed.

## Tests

Written first, each failing before its code.

- **Backend, against a real database:** the tests of the old address, moved; the two lists; the day's
  edges in Cairo, on a day the clock changes too; linked files both ways; another clinic's file number;
  every other role refused; a clinic in review refused; reading writes no row.
- **Same lines as the patient:** for one file, the default list and the patient's page have the same times.
- **Page:** each action and job in both languages; the address keeps the search; no such file, empty,
  failed, "show earlier" and its failure; the menu for each role.
- **In a browser:** Arabic and English, phone and desktop, both directions.
- `AuthorizationCoverageTest` names the endpoint, and `docs/api/contract.txt` is regenerated.
