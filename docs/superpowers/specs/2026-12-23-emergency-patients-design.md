# Emergency patients (files without an ID): design

Approved by the owner on 2026-12-23 ("Yes, run with it"), including patients who know their name
but have no card. What the owner approved is under **Rules**; what I filled in is under **My calls**.

## Why

CarePath can't open a file today without a national ID or a passport. Someone brought in
unconscious, or awake with their card at home, gets no file, so the doctor's first notes go on
paper or into the wrong file. Care must never wait for a card, and the first hour's notes must still
end up in the right person's file.

## Goals

- A doctor or nurse opens a file in seconds with nothing known, and the doctor records visits in it.
- The files still waiting for an ID are in plain sight until someone adds it.
- Adding the ID makes it a normal file with the same number.
- If the person already has a file here, their emergency visits show in that file.

## Non-goals

- Patients under 21 (guardians are their own piece).
- Merging two files that both have an ID.
- A second confirmation when a doctor links a file to their own. The access log names them.
- Closing a file whose patient never comes back. It sinks down the list.

## Anti-goals

- A national ID kept anywhere, also when someone types it into the description.
- A visit that is moved, copied or edited to put it in another file. Visits are append-only.
- A stranger's visit in someone's file, or in their portal, with no way back.
- A made-up name, person or number standing in for "we don't know".

## What people see

```
Patients                    [No ID on hand] [+ New patient]
Waiting for ID (2)
  Unidentified · file 57 · male, about 40, blue jacket · today 14:10
  Mona Ali     · file 61 · today 16:32
```

## Approaches considered

1. **Link the two files (chosen).** The emergency file stays as it was and points at the main file;
   the main file shows its visits. Nothing written changes, and undoing a wrong link is one step.
   Every place that reads "this patient's visits" has to follow the link.
2. **Keep two separate files.** No work, but the doctor who opens the main file never learns about
   the emergency. That is the old system's gap.
3. **Move the visits to the main file.** The database refuses it: a visit can't be changed. Copying
   them would leave two versions of the truth.

For the unknown person, the old system stored an invented "Unidentified Patient" with a random
number. Here such a file has no person behind it until the ID arrives.

## Rules (approved)

- **EMG-1 Opening.** Doctors and nurses only. Name, mobile, sex and a short description are all
  optional. The clinic's next file number is given, and visits work straight away.
- **EMG-2 Waiting for ID.** Doctors, nurses and the desk see these files on the Patients page,
  newest first, until an ID is added or the file is linked.
- **EMG-3 Adding the ID.** Doctors, nurses or the desk enter a national ID or passport. The file
  keeps its number and visits and becomes a normal file.
  The form warns when the ID's sex differs from the one staff wrote, because a wrong ID can't be
  removed. It can still be added: staff may have guessed.
- **EMG-4 Already a patient here.** Adding the ID is refused and names the existing file. A doctor
  confirms it is the same person, and the two files are linked. The visits show in the main file,
  marked with the file they came from. A doctor can undo a wrong link.
- **EMG-5 Under 21.** An ID of someone under 21 is refused. The file and its visits stay.
- **EMG-6 Portal.** Closed for these files until the ID is added.

## My calls

- **EMG-7 Same warning as New patient.** When a name and a mobile are both typed and match a file
  here, the form shows that file first; one tick opens a new file anyway. It never appears for an
  unknown patient. Adding an ID gives the same warning.
- **EMG-8 A normal file needs a name and a mobile,** so adding the ID asks for them if they are
  missing. The description is removed then: it was only there to tell unknown people apart.
- **EMG-9 No ID in free text.** A name or description with ten or more digits is refused in every patient
  form, as search already does.
- **EMG-10 Known to be under 21.** The form says that these patients can't be registered during the
  Beta, so the button isn't a way around the rule. Nothing checks it: nobody knows the age.
- **EMG-11 Link without the ID.** A doctor can also link by file number, for example when the person
  is registered here by passport. The main file must have an ID, so links never form a chain. Two
  files without an ID: add the ID to one, then link the other.
- **EMG-12 A linked file takes no new visits** (409); the main file does. Its visits can still be
  corrected. It leaves the waiting list, the name search and the duplicate warning, but its file
  number still finds it, because that number may be on paper.
- **EMG-13 The portal follows the link.** The patient reads the emergency visits that the doctor
  marked as visible, and can report them. The link dialog says so. After an undo they are gone from
  the next request. A report belongs to the patient who wrote it: after an undo, the next patient of
  the visit doesn't see it and can make their own. Staff still see the old one, marked as from another
  patient, but it no longer waits for an answer, and nobody can reply to it or withdraw on it.
- **EMG-14 Own-person rules follow the link.** Whoever is the patient of the main file can't correct
  an emergency visit linked to it, answer a report on it or withdraw it. Whoever reported a visit as
  its patient can't withdraw or void it as staff later either, also after an undo.
- **EMG-15 The Reports page names the main file,** since that is the one a doctor opens.
- **EMG-16 Access log.** New actions: ID added, files linked, link undone (the last two on both
  files). Each file shown in the waiting list gets a row, like a search result. Reading the main
  file's visits also writes a row for each linked file.

## Constraints

- No new dependency, and one new migration (`V16`). Merged migrations stay as they are.
- Another clinic's file answers 404, also as the main file of a link.
- Registering, adding an ID, linking and undoing take the clinic's file-number lock, so two people
  acting at once get one success and one clear refusal.
- An edit of a file's details must not undo an ID added at the same moment.
- Copy in Arabic (Egyptian) and English, right to left and left to right; CSP `'self'` only.

## Left to the builder

Layout of the dialogs and the notice on a linked file, and the exact split of the services.
