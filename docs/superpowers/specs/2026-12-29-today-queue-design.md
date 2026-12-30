# The day's queue (B8a): design

**Date:** 2026-12-29 · **Roadmap:** B8a, decision D31, on top of D30
**Status:** approved by the owner on 2026-12-30 ("Go"), with the recommended answer to each of Q0 to Q5.

The owner's prompt was checked against `main` at `fe72028`. Since then pull request 81 merged appointments and the
Today page (D30, `V22`), which already do much of what it asks. So this design is what is still missing, and where
the prompt and the merged code disagree.

## Why

A clinic without bookings should be able to run its day too: the patient walks in, gets a number, is called, is seen,
and leaves the list by themselves. Today a walk-in has to be booked and then marked as arrived, nobody can say "next",
and nothing records who did what and when.

## Goals

- A walk-in gets a number in one step.
- "Next" gives the same patient to whoever presses it.
- A doctor sees who is inside and who is next without reading a table.
- Every step keeps who did it and when.

## Non-goals

Doctors' working hours and slots, departments, a waiting-room screen, the patient's portal, SMS, payments, sharing
files between clinics. No table or column is made for them.

## Anti-goals

- Two lists for one waiting room.
- "Nobody is waiting" when the list couldn't be read.
- Medical data on a screen that reception sees.
- A list that stops because one patient can't be closed.

## What the prompt says, and what is there now

| Prompt | On `main` now | This design |
|---|---|---|
| No endpoint makes a department; list by doctor | True | Same |
| Administrators see no list; doctors, nurses and receptionists do | Built | Same |
| A doctor alone can run it | Built, on their own list | Same |
| Last migration is `V21` | **`V22`** | The new one is `V23` |
| 1. States | Built under other names: `WITH_DOCTOR` is "called". No way to leave from there | QUE-1 |
| 2. Append-only events | **Missing.** The row changes; only the last person is kept | QUE-2 |
| 3. One live turn in the clinic | **Differs:** one for each doctor and day | QUE-3 |
| 4. One count for the clinic, new at midnight | **Differs:** a count for each doctor; the day ends at 05:00 | Q4, Q5 |
| 5. `call-next` | **Missing.** Only "Call in" on a line | QUE-5 |
| 6. One called patient for each doctor | **Missing** | QUE-6 |
| 7. The visit closes the turn | Built, in one transaction. The visit isn't linked | QUE-7 |
| 8. Active role and verified licence | **Half:** the licence isn't checked | QUE-8 |
| 9. Yesterday's list is gone, without a job | Built | Same |
| 10. What the answer holds | Built, plus a mobile and a note; no times | QUE-10 |
| 11. Another clinic is 404 | Built | Same |
| `/staff/queue` and its tab | Built as `/staff/today` | Same address, no second tab |

## Questions for the owner

**Q0. One list or two?**

| | Good | Bad |
|---|---|---|
| **A. Build on Today (recommended)** | One list: booked and walk-in patients wait together | The rules below have to fit with bookings |
| B. A separate queue, as the prompt is written | Clean, append-only from the first day | Two lists and two numbers for one waiting room; one visit has to close both |
| C. Take appointments out and build the queue | The prompt as written | Throws away what was merged today; booking is then built again |

**Q1. The patient is finished and there is no visit** (a repeat prescription).

| | Good | Bad |
|---|---|---|
| A. Only the doctor presses "Done without a visit" (the owner's suggestion) | Only the doctor says that nothing needed writing | If the doctor isn't at the screen, reception can't call anyone else (QUE-6) |
| **B. Anyone on the list, as now, and the doctor sees "without a visit" beside it (recommended)** | The list never stops, and a missing visit shows | Reception can close a turn too early; it can be undone the same day |

**Q2. The access log and a list that refreshes.** The owner's suggestion is almost what is built: a line for each
change, and one line a day for each staff member and patient for being on the list. One gap: two reads at the same
moment can both write that line.

| | Good | Bad |
|---|---|---|
| **A. Take a database lock for that person's own reads before looking (recommended)** | No new table; the second read sees the first one's line. The code already does this for sign-ins | Two tabs of one person wait a few milliseconds for each other |
| B. A table with one row for each person, patient and day | The database itself refuses the second | A table that only serves the log |

The patient sees nothing about being on a list: searches and lists are left out of their log. They see one kind of
line, "Booked or changed your appointment", for arriving, being called and every other step. An administrator sees both.
If the same person already found the patient in a search that day, that line counts and no second one is written.

**Q3. The page after signing in.**

| | Good | Bad |
|---|---|---|
| **A. Today for all three, as now (recommended)** | A doctor's next patient is there; a doctor alone needs it as much as reception | Whoever only looks up files makes one more click |
| B. Today for reception, Patients for doctors and nurses (the owner's suggestion) | As it was before today for them | The big "next patient" is on a page they have to go to |

**Q4. Whose count is the number?**

| | Good | Bad |
|---|---|---|
| **A. The doctor's, as now, always shown with the doctor's name (recommended)** | "Number 3" by phone means that two are before you | Two people in the waiting room can both be 3: Dr. Mona's and Dr. Karim's |
| B. The clinic's | No two the same | Someone booking with Dr. Karim hears 14 when they are his third. Days already booked have repeated numbers. Going back to the old version would then fail, which the prompt says to stop for |

In a clinic with one doctor the two are the same.

**Q5. When does the day end?**

| | Good | Bad |
|---|---|---|
| **A. 05:00 in Cairo, as now (recommended)** | An evening clinic keeps its list, numbers and waiting patients after twelve | The prompt's 23:59 / 00:01 test becomes 04:59 / 05:00 |
| B. Midnight in Cairo | The calendar's day | At 00:00 whoever is still waiting disappears from the list |

## What people see

Doctor, on a phone:

```
Today · Dr. Mona · Tue 29 Dec
Waiting 4 · With doctor 1 · Done 6 · Left 1

WITH YOU NOW                    NEXT PATIENT
 3  Ahmed Ali                    4  Sara Hassan
 called 6:12                     waiting since 5:40
 [Open the file]                 [Call]
 [Back to the list] [Left]
 [Done without a visit]
```

"Call" can't be pressed while someone is inside. Below stays the list that is there now.

Reception: **Patient arrived** beside **Book**. It opens the same patient search, with "New patient" in it, then the
doctor (already chosen if there is one), then the number in large type: `Dr. Mona · 5`.

The list is read every 20 seconds (30 now) and rests while the tab is hidden, as now. When a read fails, the last list
stays with the time it was read, and the page stops saying that nobody waits or is inside. A read that isn't answered
counts as failed. If there is no list, the page says that it couldn't be read. Phone first, both languages.

## Rules

- **QUE-1 Steps.** The steps of APT-6 stay, with two changes. `WITH_DOCTOR` may become `CANCELLED`. A turn cancelled
  after the patient arrived is shown and counted as **Left**; it isn't a new state, because the version of the app
  before this one couldn't read it. The wrong file of someone who waits is swapped in one step, and nothing else changes. A finished turn can still be undone, on the same day only for Done.
- **QUE-2 Every step is kept.** A new append-only table, `appointment_event`: from, to, doctor, day, number, visit, who
  and when. It is written in the step's own transaction. The current state stays on the appointment.
- **QUE-3 One place at a time.** A patient can be booked with two doctors on one day, but waits for or is with only one
  of them. All linked files count as one patient. A linked file itself is refused (`PATIENT_FILE_LINKED`).
- **QUE-4 A walk-in** is a booking for today that has already arrived, made in one step. If the patient is booked with
  that doctor today, that booking is marked as arrived and keeps its number.
- **QUE-5 Next** is the waiting patient with the lowest number. Someone called who didn't come in goes back to the
  list, and "Next" takes them only after those who haven't been called. Any line can still be called directly.
- **QUE-6 One inside.** A doctor has at most one patient with them. Whoever presses second is told, and sees who is in.
- **QUE-7 The visit** closes the turn as in APT-7, and the event names the visit. A visit written after "Done" is
  linked too, so it no longer shows as "without a visit". If the patient has come back and waits again by then, the visit
  is the finished turn's, and they stay on the list. Corrections and visits dated another day don't touch
  today's turn. `RecordVisitRequest` doesn't change.
- **QUE-8 The licence.** Marking an arrival and calling need the doctor to have an active role and a verified licence at
  that moment. Booking ahead and every other step don't: a turn can always be closed.
- **QUE-9 Yesterday** isn't on today's list. No scheduled job.
- **QUE-10 The answer** gains the times of arrival, call and end, which line "Next" would take, and, for a doctor reading their own list only,
  whether a turn ended without a visit. Nobody else gets the time of the call once a turn is done: one that is done but was
  never called was closed by a visit. No diagnosis, visit text, allergy or national ID.
- **QUE-11 Another clinic's** appointment, doctor or patient is 404. So is another doctor's, for a doctor.

## Where this differs from the prompt, and why

1. **Rules 2 and 3 can't both hold as written.** If the state is worked out from events, the database has no column on
   which to allow one live turn. So the state stays on the row, and the events are its history.
2. **Rule 5 with rule 1:** if whoever was called and didn't come in goes back as the oldest, "Next" calls them again,
   for ever. QUE-5 puts them after the others.
3. **"The oldest waiting" is the lowest number here, not the first to arrive.** Otherwise the number given by phone
   means nothing. For walk-ins only, the two are the same.
4. **"What is finished never changes":** the review of pull request 81 showed a double press marking patients as done
   with no way back. The undo stays, and is now recorded.
5. **Rule 7 is wider now, and stays so:** a visit also closes a turn that nobody called, so a doctor who opens the file
   straight away doesn't leave it hanging.
6. **Rule 10, "no notes":** a booking has a short note from reception (300 characters), and someone could type a symptom
   there. It stays, with a line under the box: "Not for symptoms or diagnoses". **The owner can also have it taken off
   the list.** The full mobile shows only for a booking without a file, because nobody could call them otherwise.

## How it is built

`V23` only adds: the table `appointment_event`, and a unique key on `(facility_id, id)` of `appointment` and of `visit`
for its composite keys (both tables are locked for the moment it takes). The table takes new rows only, by trigger and
by grant. The version of the app before this one runs on the new database, without writing events. Appointments from
before `V23` have no times, and the page leaves them out.

| Method | Path under `/api/v1` | Who | |
|---|---|---|---|
| POST | `/appointments/arrivals` | doctor, nurse, receptionist | New: `doctor_id`, `patient_id` (QUE-4) |
| POST | `/appointments/call-next` | doctor, nurse, receptionist | New: `doctor_id` (QUE-5) |
| POST | `/appointments/{id}/status` | as now | One more step; QUE-3, QUE-6 and QUE-8 |
| GET | `/appointments` | as now | The new fields of QUE-10 |

New codes, all 409: `APPOINTMENT_NONE_WAITING`, `APPOINTMENT_DOCTOR_BUSY`, `APPOINTMENT_ELSEWHERE` and
`APPOINTMENT_DOCTOR_UNVERIFIED` (`DOCTOR_NOT_VERIFIED` speaks to the doctor about their own licence).

- Arriving takes the clinic's file-number lock, which linking files takes, so two arrivals, or an arrival and a link, can't cross.
  A unique index couldn't do this: it doesn't know which files are linked.
- Calling takes the lock of that doctor's day. Locks are always taken in one order: files, day, appointment.
- No new `AuditAction`: `CHANGE_APPOINTMENT` covers every step.

## My calls

- Reception can press "Next" for a doctor, as it can press "Call in" now. The prompt names the doctor and the nurse.
- A doctor whose licence isn't verified keeps their list and can close turns. The page says why calling is off.
- The four counts are worked out on the page from the list it already has.
- The backend pull request also carries the words for its new refusals, because the page that is there now will meet them.

## Known limits

- Two doctors' patients can have the same number (Q4).
- A doctor who wants two patients inside at once has to send one back to the list.
- A patient under 21 still can't be registered, so can't arrive.
- Linking two files that are both waiting leaves two turns for one patient. The link matters more, so it isn't refused:
  close one of the turns.
- A patient who booked by phone without a file and is added with "Patient arrived" gets a second line. Use "Arrived" on
  their own line.
- The list and its times are read one after the other. If a line changes in between, one reading can miss its times or name
  the wrong next patient, until the page reads again. "Next" itself always calls the right one.
- A visit written before the patient was put on the list isn't linked to that turn. If somebody then presses Done, it shows
  "without a visit".
- A line left waiting yesterday can still be called and marked as done on yesterday's list, for whoever was in fact seen.
- A turn closed before `V23` never shows "without a visit".

## Tests that matter

The prompt's list, with these changes:

- 50 walk-ins at once for one doctor: numbers 1 to 50, none missing.
- The same patient added twice at once, for one doctor and for two: one turn. The same for a main file and one being linked.
- Doctor and nurse press "Next" at once: one patient, and the second press is refused.
- Someone sent back to the list isn't the next one called while others wait.
- A visit that fails leaves the turn as it was; one that succeeds closes it and is linked.
- A correction, a visit dated yesterday and another doctor's visit leave today's turn alone.
- 04:59 and 05:00 in Cairo are two days (Q5).
- A licence withdrawn during the day: calling is refused, "Left" works.
- `UPDATE` and `DELETE` on the events are refused, for the owner of the tables and for `carepath_app`.
- Two reads of the list at once by one person write one line in the log.
- Two clinics, an administrator alone, and every visit test unchanged.

## Texts

| Where | Arabic | English |
|---|---|---|
| Button | مريض وصل | Patient arrived |
| Inside | معاك دلوقتي | With you now |
| Next | المريض الجاي | Next patient |
| Call | نادي | Call |
| Open | افتح الملف | Open the file |
| Back | رجّعه للقايمة | Back to the list |
| Left | مشي | Left |
| Done | خلص من غير زيارة | Done without a visit |
| Counts | مستني / عند الدكتور / خلص / مشي | Waiting / With doctor / Done / Left |
| Stale | دي نسخة الساعة {time}. معرفناش نحدّثها. | This is the list from {time}. We couldn't refresh it. |
| Doctor busy | في مريض عند الدكتور. خلّصه أو رجّعه الأول. | The doctor has a patient. Finish or send them back first. |
| Nobody waiting | مفيش حد مستني دلوقتي. | Nobody is waiting now. |
| An old list, and nobody on it | مش قادرين نعرف دلوقتي. | We can't tell right now. |
| At another doctor | المريض ده عند دكتور تاني دلوقتي. | This patient is with or waiting for another doctor. |
| Licence | ترخيص الدكتور مش موثّق، فمينفعش يستقبل مرضى دلوقتي. | The doctor's licence isn't verified, so they can't take patients now. |
| Under the note | مش للأعراض ولا التشخيص. | Not for symptoms or diagnoses. |
