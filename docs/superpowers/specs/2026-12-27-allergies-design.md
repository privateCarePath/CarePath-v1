# Allergies: design

**Date:** 2026-12-27
**Status:** approved by the owner on 2026-12-27 ("Approved").

The owner chose allergies only ("Allergies only") and a separate line for each one ("One line each"). The other
points were suggested in the conversation; what I filled in while writing this down is under **My calls**.
This closes roadmap Unknown #2 (clinical facts) and replaces the old app's `PatientClinicalFactController`.

## Why

A doctor must see what a patient is allergic to before they treat them. Today an allergy can only be written
inside a visit, where the next doctor may miss it, and a nurse who hears of one has nowhere to put it.

## Goals

- A doctor or nurse who opens a patient's file sees the allergies first.
- Three answers never look alike: these allergies, asked and none known, nothing written.
- Adding one takes a few seconds. Nothing written is ever lost.
- The patient sees what each clinic wrote.

## Non-goals

- Long-term illnesses, medicines and past operations.
- Checking a medicine against the allergies. CarePath holds no prescriptions.
- A fixed list of substances, how severe an allergy is, or a doctor's "confirm" step for what a nurse wrote.
- Sharing allergies between clinics. Each clinic sees what it wrote itself, as with visits.
- The patient adding or reporting an allergy in the portal.
- Allergies on the printed visit and in the patient's PDF. The PDF already says that they aren't in it.
- Asking again after some time. The date shows how old an answer is.

## Anti-goals

- "No allergies" on the screen when nobody asked, when the list couldn't be read, or when the reader isn't
  allowed to see it.
- An allergy that disappears without a name, a time and a reason.
- An allergy in an emergency file that whoever opens the patient's own file doesn't see.

## What people see

At the top of the file, above the details, for doctors and nurses:

```
⚠ Allergies                                                    [Add allergy]
  Penicillin · rash            Nurse Hoda, 3 Dec 2026    [Correct] [Remove]
  Peanuts                      Dr Mona, 12 Dec 2026      [Correct] [Remove]
  ▸ Earlier entries (1)

✓ No known allergies           Dr Mona asked, 3 Dec 2026  [Add allergy] [Remove]

? No allergies written here. That doesn't mean the patient has none.
                                       [Add allergy] [No known allergies]
```

- **Add allergy** asks for the substance and, if known, what happens. It says that the patient can read both.
- **No known allergies** first asks: "Did you ask the patient, and they know of none?"
- **Correct** and **Remove** ask for a reason.
- **Earlier entries** shows what was corrected or removed: who, when and why.
- If the list can't be read: "Allergies couldn't be loaded. Don't treat this as none", with **Try again**.
- Reception sees one line: doctors and nurses keep the allergies, so tell them if the patient mentions one.

The window where a doctor records a visit shows the same three answers at its top, without buttons.

In the portal, the patient's home page gets **Your allergies**, clinic by clinic:

```
Your allergies
Nile Clinic      Penicillin · rash          written 3 December 2026
Delta Clinic     No known allergies         written 12 December 2026
Giza Clinic      Nothing written yet
Something wrong or missing? Tell the clinic.
```

## Approaches considered

1. **One line for each allergy, with a history (the owner's choice).** Each line has its writer and date, and two
   people can add at once. The most work, but visits already keep their history this way.
2. **One shared note per patient.** Quicker to build. Every edit rewrites the whole note, so an allergy can be
   dropped without anyone noticing.
3. **A field in the patient's details.** The least work, but reception can edit those and old values aren't kept.

## Rules

- **ALG-1 Reading.** Doctors and nurses. Reception and administrators get 403. A doctor whose licence isn't
  verified yet can read, as with visits.
- **ALG-2 Adding.** Doctors and nurses with an active role at the clinic, "no known allergies" included. A licence
  isn't needed: a nurse may add without one, and an allergy left out does more harm than one too many.
- **ALG-3 Correcting and removing.** Doctors with a verified licence (LIC-1), with a reason.
- **ALG-4 Nothing changes or disappears.** A correction is a new line that replaces the old one. A removal is a
  record of its own. The database refuses to change or delete either.
- **ALG-5 One end.** A line is corrected or removed once. Whoever comes second is told that it has changed, and
  sees the new list.
- **ALG-6 "No known allergies"** is refused while an allergy stands. It stops counting once an allergy is added
  after it, and doesn't come back when that allergy is removed: the file then says that nothing is written.
  It can be removed but not corrected.
- **ALG-7 An allergy always wins.** If a standing allergy and "no known allergies" meet, as when two files are linked,
  only the allergy shows.
- **ALG-8 Linked files.** The patient's own file and its linked emergency files show one list, and each line from
  an emergency file names it. A linked file shows the same list, without buttons: new lines go into the
  patient's own file. A corrected line stays in the file it was written in, so undoing the link separates them
  again.
- **ALG-9 Not your own.** Nobody adds, corrects or removes a line in their own file, as with visits (VIS-R5).
- **ALG-10 Another clinic's** patient or line answers 404.
- **ALG-11 The log.** Each reading and each change writes one line per file. A change says only "Changed the
  allergies", so an administrator who reads the log doesn't learn whether the patient has one. The patient's
  own log gets one new kind: "Opened or changed your allergies".
- **ALG-12 The patient** sees the lines that stand at every clinic they have access to, with the clinic and the date.
  Staff names, reasons and earlier entries aren't shown. The same access rules as visits apply: removed access
  ends it, a suspended clinic doesn't.

## How it is built

A new `allergy` module in the backend, next to `visit`, and one new migration (V21).

| Table | Holds |
|---|---|
| `allergy_entry` | clinic, file, kind (`ALLERGY` or `NONE_KNOWN`), substance, reaction, writer, time |
| `allergy_entry_end` | the entry it ends (unique), who, when, the reason, and the entry that replaces it, if any |

Both take only new rows, by trigger and by grant, like `visit`. A check keeps a substance on every allergy and
off every "none known".

| Method | Path under `/api/v1` | Who |
|---|---|---|
| GET | `/patients/{patientId}/allergies` | doctor, nurse |
| POST | `/patients/{patientId}/allergies` | doctor, nurse |
| POST | `/patients/{patientId}/allergies/none-known` | doctor, nurse |
| POST | `/allergies/{id}/correct` | verified doctor |
| POST | `/allergies/{id}/remove` | verified doctor |
| GET | `/portal/allergies` | patient |

- The answer names its state (`LISTED`, `NONE_KNOWN` or `NOT_RECORDED`), so no screen has to work it out from an
  empty list. Every change answers with the whole new list.
- Changes take the clinic lock that linking files takes, so adding, linking and "none known" can't cross.
- `PatientResponse` stays as it is: reception reads it.

## My calls

- Limits: substance 200 characters, what happens 500, reason 1,000.
- The same substance can't stand twice in one patient's list (capital letters and spaces ignored). This also
  catches a double press.
- At most 50 standing allergies per patient (one more is refused with a message that says so), and the newest 100
  earlier entries are shown. So the list needs no pages. The answer also says how many earlier entries there are
  (`earlier_total`), and the page says when it shows only the newest.
- When two linked files both list penicillin, both lines show, each with its writer.
- The visit window reads the list again when it opens, because the file may have been open for a while. That adds
  one line to the log. Until the answer comes, the last list stays and the window says that it is checking. A
  failed reading shows the warning and doesn't block the visit.
- Allergies can be added to a file without an ID: emergencies need them most.
- The portal list shares the allowance of 30 readings a minute that visits and the access log use.
- The block uses an icon and words as well as colour, for people who can't tell the colours apart.

## Known limits

- A nurse who makes a typing mistake needs a doctor to correct it.
- A doctor can't see an allergy that another clinic wrote.
- Allergies already written inside visits aren't moved. Every file starts with "nothing written".
- The patient reads whatever is typed, also when it comes from a visit the doctor hid. The window says so.

## Texts

| Where | Arabic | English |
|---|---|---|
| Title | الحساسية | Allergies |
| Add | ضيف حساسية | Add allergy |
| None known | مفيش حساسية معروفة | No known allergies |
| Nothing written | مفيش حساسية مكتوبة هنا. ده مش معناه إن المريض معندوش. | No allergies written here. That doesn't mean the patient has none. |
| Question | سألت المريض وقال إنه ميعرفش إن عنده حساسية؟ | Did you ask the patient, and they know of none? |
| Substance | حساسية من إيه؟ | Allergic to |
| What happens | بيحصله إيه؟ (لو معروف) | What happens? (if known) |
| Note in the window | المريض بيقدر يقرا اللي هتكتبه هنا. | The patient can read what you write here. |
| Correct / Remove | صحّح / شيل | Correct / Remove |
| Reason | السبب | Reason |
| Earlier entries | المكتوب قبل كده ({count}) | Earlier entries ({count}) |
| Only the newest are shown | دول أحدث {count} بس. | These are the newest {count}. |
| Reading the list again | بنشوف لو فيه تغيير… | Checking for changes… |
| Not loaded | الحساسية ماتحمّلتش. ده مش معناه إن مفيش. | Allergies couldn't be loaded. Don't treat this as none. |
| Reception | الحساسية بيكتبها الدكاترة والتمريض. لو المريض قالك على حاجة، بلّغهم. | Doctors and nurses keep the allergies. If the patient mentions one, tell them. |
| Already on the list | الحساسية دي مكتوبة قبل كده. | This allergy is already on the list. |
| Someone was first | حد تاني غيّر السطر ده. دي القايمة الجديدة. | Someone else changed this line. This is the new list. |
| Portal title | الحساسية عندك | Your allergies |
| Portal, nothing | لسه مفيش حاجة مكتوبة | Nothing written yet |
| Portal, wrong | في حاجة غلط أو ناقصة؟ قول للعيادة. | Something wrong or missing? Tell the clinic. |
| Log | فتح الحساسية / تعديل الحساسية | Opened the allergies / Changed the allergies |
| Patient's log | فتح الحساسية بتاعتك أو تعديلها | Opened or changed your allergies |

## Tests that matter

- Reception, an administrator, another clinic and a revoked nurse get no allergy, on any path.
- A failed reading never shows "none", in the file, the visit window and the portal.
- None known, then an allergy, then its removal: the file says that nothing is written.
- Two people correct and remove one line at the same moment: one wins, one history.
- An emergency file with an allergy is linked to a file with "none known": both files show the allergy. Undoing the link
  separates them.
- The database refuses to change or delete a row, also as the app's own user.
- In a real browser: both languages and directions, a phone's width, and a Latin drug name on an Arabic page.
- The rules in `CLAUDE.md`: the contract, `AuthorizationCoverageTest`, `EndpointRules`, the grants, and
  `deploy/check/journey.py`.
