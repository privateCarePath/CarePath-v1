# Doctor licence check: design

Approved by the owner on 2026-12-25 ("CarePath checks", then "Approve design").

Roadmap phase A10. It replaces the old project's doctor-credential gate (rules STF-R13 to R23).

## Why

Today nobody checks that a doctor is a doctor. A clinic's administrator ticks "Doctor", types a
specialty, and that person can record visits. Patients read those visits and show them to other doctors,
so what is in a file should come from someone whose licence was looked at by someone outside the clinic.

## Goals

- A doctor can't record or correct a visit until the CarePath operator has checked their licence.
- The operator sees who is waiting, checks them with little typing, and can take a verification back.
- The doctor always sees where they stand and what to do next.

## Non-goals

- An automatic check. We found no service that our server could ask.
- Photos of the card. There is no file storage yet (B4, B5).
- Expiry dates and reminders. We couldn't confirm how often a licence is renewed. The operator can
  withdraw a verification at any time.
- Nurses and reception. A badge for patients. Emails about a decision, or to the operator about a new
  request.

## What people see

### The doctor: My account

```
Syndicate licence
A doctor records visits once CarePath has checked their licence.

Syndicate          ( ) Doctors  ( ) Dentists  ( ) Physiotherapists
Registration no.   [            ]     The number on your syndicate card
[ Send for checking ]
```

| State | What the panel shows |
|---|---|
| Not sent | The form above |
| Waiting | Syndicate, number, the day it was sent, "Change the number" |
| Verified | Syndicate, number, the day it was verified. No button |
| Rejected or withdrawn | The operator's reason, and the form again |

On every staff page, a doctor who isn't verified sees one strip under the top bar, with a link to My
account. In a patient's file, "Record visit" and "Correct" aren't there, and one line says why.

### The operator: a Doctors page in the console

```
Clinics   Doctors (3)

[ Waiting 3 ]  [ Verified ]  [ Rejected ]  [ Withdrawn ]
Name             Clinic         Specialty     Syndicate   Number    Sent
Dr Hana Adel     Nile Clinic    Neurology     Doctors     204417    25 December 2026
```

One doctor's page, `/platform/doctors/{id}`:

```
‹ Doctors
Dr Hana Adel    Waiting                         [ Reject ]  [ Verify doctor ]

Clinic       Nile Clinic (Verified), 0862345561
Email        hana@example.com
Specialty    Neurology
Syndicate    Doctors        [ Open the syndicate's search ]
Number       204417         [ Copy ]

! The same number was sent by Dr Hana Adel at Delta Clinic (Verified).

Before you verify
[ ] The syndicate lists this name, and the specialty fits
[ ] I saw the syndicate card, and the name and number match
Your ticks are recorded with the verification.

History
```

"Withdraw verification" replaces the two buttons once a doctor is verified. Reject and Withdraw ask for a
reason, and say that the doctor will read it.

### The clinic's administrator

One line on a doctor's staff page: "Licence: Verified", "Waiting for CarePath", "Rejected", "Withdrawn"
or "Not sent". Never the number, and never the reason.

### Words

| Text | Arabic | English |
|---|---|---|
| Panel | ترخيص النقابة | Syndicate licence |
| Panel, note | تقدر تسجّل زيارات بعد ما CarePath تراجع ترخيصك. | You can record visits once CarePath has checked your licence. |
| Syndicates | نقابة الأطباء · نقابة أطباء الأسنان · نقابة العلاج الطبيعي | Doctors · Dentists · Physiotherapists |
| Number | رقم القيد | Registration number |
| Number, hint | الرقم اللي على كارنيه النقابة. مش الرقم القومي. | The number on your syndicate card. Not your national ID. |
| Send | ابعت للمراجعة | Send for checking |
| Waiting | مستني مراجعة CarePath من {date}. ممكن نكلم العيادة عشان نشوف الكارنيه. | Waiting for CarePath since {date}. We may call the clinic to see your card. |
| Change | غيّر الرقم | Change the number |
| Verified | ترخيصك اتراجع يوم {date}. | Your licence was checked on {date}. |
| Rejected | الترخيص ماتقبلش: {reason} | Your licence wasn't accepted: {reason} |
| Withdrawn | توثيق ترخيصك اتسحب: {reason} | Your verification was withdrawn: {reason} |
| Bad number | اكتب رقم القيد: من 3 لـ 12 رقم أو حرف. | Enter the registration number: 3 to 12 digits or letters. |
| Strip, not sent | عشان تسجّل زيارات، ابعت رقم القيد بتاعك. | To record visits, send your registration number. |
| Strip, waiting | ترخيصك لسه بيتراجع. تقدر تفتح الملفات، بس مش هتقدر تسجّل زيارات دلوقتي. | Your licence is being checked. You can open files, but not record visits yet. |
| Strip, rejected or withdrawn | مش هتقدر تسجّل زيارات دلوقتي. السبب في حسابي. | You can't record visits now. The reason is in My account. |
| Strip, link | افتح حسابي | Open My account |
| Refused while saving | ماتسجّلش. ترخيصك مش موثّق دلوقتي. انسخ اللي كتبته قبل ما تقفل. | Not saved. Your licence isn't verified now. Copy what you wrote before you close this. |
| Console tab | الأطباء | Doctors |
| Console states | مستني · موثّق · مرفوض · مسحوب | Waiting · Verified · Rejected · Withdrawn |
| Open search | افتح بحث النقابة | Open the syndicate's search |
| Check 1 | الاسم موجود في النقابة، والتخصص مناسب | The syndicate lists this name, and the specialty fits |
| Check 2 | شفت كارنيه النقابة، والاسم والرقم مطابقين | I saw the syndicate card, and the name and number match |
| Same number | نفس الرقم بعته {name} في {clinic} ({status}). | The same number was sent by {name} at {clinic} ({status}). |
| Verify | توثيق الطبيب | Verify doctor |
| Withdraw | سحب التوثيق | Withdraw verification |
| Reason, note | الطبيب هيقرا السبب ده. | The doctor will read this reason. |
| Changed meanwhile | الطلب ده اتغيّر. حمّل الصفحة تاني. | This request has changed. Load the page again. |
| Administrator's line | الترخيص: موثّق · مستني CarePath · مرفوض · مسحوب · لسه مابعتش | Licence: Verified · Waiting for CarePath · Rejected · Withdrawn · Not sent |

## Approaches considered

1. **The CarePath operator checks (chosen by the owner).** Independent of the clinic. It costs the operator
   some minutes for each new doctor, and the doctor waits.
2. **The clinic's administrator checks.** Faster, but the administrator is often the doctor, who would
   approve themselves.
3. **The old project's version.** Option 1 with the number encrypted, a logged "reveal", conflict reports
   and the doctor's national ID. Much more to build, and it had no screens.

## Rules

- **LIC-1 The gate.** These need a verified licence: recording a visit, correcting one, answering a
  patient's report as a doctor, giving a patient their portal link, and linking or unlinking an emergency
  file. Otherwise `403 DOCTOR_NOT_VERIFIED`, and nothing is written. The server reads the state on each
  request, so it never comes from the sign-in token.
- **LIC-2 Reading stays open.** Files, visits, searches, registering patients and printing work as today.
- **LIC-3 Another role still counts.** A doctor who is also an administrator answers a report as the
  administrator, and the answer says so. What administrators do today doesn't change.
- **LIC-4 No grace period and no off switch,** as the roadmap decided. This closes Unknown #6.
- **LIC-5 One check per login.** A doctor at two clinics has two logins, and each is checked. A doctor who
  leaves and is invited again keeps the login, so the check stands. If the clinic types another specialty
  then, the same number goes back to waiting as a new request: the operator ticked that the old one fits.
- **LIC-6 Whose licence** always comes from the session. No address or field names another doctor.
- **LIC-7 The number.** Arabic and Persian digits are stored as ASCII. Compared without spaces, dashes or
  letter case, it has 3 to 12 letters or digits. A 14-digit national ID is therefore refused, and never
  stored or logged. The number is in no log and no `toString`; only the doctor and the operator see it.
- **LIC-8 One open request per login.** Sending another number while one waits replaces it. The same number
  sent again changes nothing. A verified licence can't be changed by the doctor. After a rejection or a
  withdrawal they can send again, and the operator decides again.
- **LIC-9 The operator decides on what they saw.** Verifying or rejecting works only while that very request
  still waits. If the doctor changed the number, or another tab decided first, it is `409 LICENCE_CHANGED`.
- **LIC-10 Both ticks are needed to verify,** on the server too. The search shows that such a doctor
  exists; the card shows that this person is that doctor.
- **LIC-11 The same number twice** isn't refused, and the doctor isn't told: the number would then reveal
  who else uses CarePath. The operator sees every other login with that syndicate and number, with its
  name, clinic and state.
- **LIC-12 Withdrawing** works on the doctor's next request. Visits they recorded stay as they are.
- **LIC-13 Every decision is recorded:** which operator, which request, when, and the ticks or the reason.
  Decisions are never changed or deleted.
- **LIC-14 Who is listed.** Doctors with an active doctor role at a clinic that is pending or verified. The
  owner of a clinic in review who is also a doctor can send their number then, so both can be checked
  together.
  Someone who left isn't listed, but their page still opens by its address, and a verification can still be
  withdrawn there.
- **LIC-15 Limits.** A doctor can send 5 times an hour, and is refused if the limiter can't be reached.

## API

| Method and path | Who | What |
|---|---|---|
| `GET /api/v1/me/licence` | DOCTOR | State, syndicate, number, dates, reason |
| `PUT /api/v1/me/licence` | DOCTOR | `syndicate`, `number`; answers like the GET |
| `GET /api/v1/platform/doctors?status=&cursor=` | operator | 50 at a time, and the number waiting. Waiting: oldest first; others: newest first |
| `GET /api/v1/platform/doctors/{id}` | operator | One request, the same number elsewhere, and this login's history |
| `POST /api/v1/platform/doctors/{id}/verify` | operator | `checks`: `REGISTER`, `CARD` |
| `POST /api/v1/platform/doctors/{id}/reject` | operator | `reason`, at most 500 characters |
| `POST /api/v1/platform/doctors/{id}/withdraw` | operator | `reason`, at most 500 characters |

- `{id}` is the request, not the doctor. An unknown one is 404.
- `GET /api/v1/clinic/staff/people/{personId}` gains `licence_status` for a doctor.
- New codes: `DOCTOR_NOT_VERIFIED` (403), `LICENCE_VERIFIED` (409, the doctor changes a verified one),
  `LICENCE_CHANGED` (409), `LICENCE_CHECKS_REQUIRED` (400), `LICENCE_NOT_FOUND` (404).
- Answers with a number are `no-store`.

## Data: migration V19

- **`doctor_licence`**, one row per request: clinic, login, syndicate (`DOCTORS`, `DENTISTS`,
  `PHYSIOTHERAPISTS`), number, a comparison key made by the database (`carepath_license_key`, from V8),
  state (`PENDING`, `VERIFIED`, `REJECTED`, `WITHDRAWN`, `REPLACED`), and the dates and reason of the latest
  decision. At most one `PENDING` or `VERIFIED` row per login, held by a unique index. An index on
  syndicate and key. The key's length (3 to 12) is a check in the database too.
- **`platform_admin_audit_log`** gains the actions `DOCTOR_VERIFY`, `DOCTOR_REJECT` and `DOCTOR_WITHDRAW`, and
  the request's id, required for those three. A clinic's own history in the console leaves them out.
- The usual conditional grants for `carepath_app`, without DELETE.

Nobody is entered as verified by the migration.

## My calls

- **Three syndicates.** The syndicate search we found is the doctors' own. For dentists and physiotherapists
  the page has no search button, and the first tick means asking that syndicate.
- **The gate covers every change only a doctor can make,** not just visits. A portal link opens a
  patient's record, so it matters as much.
- **An unchecked doctor can still read visits.** The administrator has let them in as staff, and a new doctor
  who can't read a file can't work. The access log shows what they opened.
- **The number is stored readable,** like a clinic's licence number. It isn't a national ID.
- **The operator sees the card outside CarePath,** on a call or in a message. Nothing about it is stored
  but the tick. The guide will say to delete the photo afterwards.
- **The syndicate search opens in a new tab.** The address is fixed in our code and holds nothing about the
  doctor.
- **One pull request,** backend and pages together.

## Known limits

- **Release day.** No existing doctor can record visits until they send their number and the operator
  verifies them. To keep it short: tell the clinics a few days before, collect the photos of the cards then,
  release outside clinic hours, and verify each doctor as their number arrives. This goes in
  `deploy/server/README.md`.
- The operator isn't told about a new request. They see the count when they open the console.
- A doctor's name typed wrong in the invite can't be corrected. A specialty can, by removing the doctor and
  inviting them again, and then it is checked again (`docs/LATER.md`).
- A forged card, shown well, passes. The check is a person looking.

## Tests

Written first, each failing before its code.

- **Backend, against a real database:** each rule LIC-1 to LIC-15; every gated action in every state;
  a doctor who is also an administrator; a verification withdrawn between opening a visit and saving it;
  a number changed while the operator verifies; two operators at once; the same number written another way,
  in another clinic; a national ID typed as the number, refused and in no log; other roles, a clinic in
  review and a suspended clinic.
- **Migration:** existing doctors, visits and the operator's history after V19.
- **Pages:** both languages; each state on My account; the strip; the visits area; a refused save keeps the
  typed text; the console's list, page, ticks, warning and dialogs.
- **In a browser:** Arabic and English, phone and desktop, both directions, and the whole path: send, verify,
  record a visit, withdraw, refused.
- `AuthorizationCoverageTest`, `PendingClinicGateIT` and `AppRoleGrantsIT` name what is new, and
  `docs/api/contract.txt` is regenerated.
