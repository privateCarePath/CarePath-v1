# Printing one visit: design

Approved by the owner on 2026-12-24 ("Approve design"), who also chose that a visit hidden from the
patient can't be printed. What I filled in while writing this down is under **My calls**.

Roadmap phase A9, third piece. It replaces the old app's `staff/PrintSummary.tsx`.

## Why

A patient leaves the clinic with a clean paper of the visit, to keep or to show another doctor. Until now
only a patient with portal access can take anything home, and only their whole history.

## Goals

- A doctor prints one visit in two presses.
- The paper reads correctly in Arabic and English, also when a note runs over several pages.
- It never says more than the patient may read.

## Non-goals

- Printing by nurses, receptionists or administrators. Only doctors read visits.
- A prescription form, a digital signature or a QR code.
- Printing several visits, or the whole file.
- The clinic's phone number: the staff app doesn't receive it today.

## Anti-goals

- A paper that gives the patient what the doctor hid from them.
- Two papers of one visit with no way to tell which one counts.

## What people see

Each visit in the patient's file has a **Print** button. It opens a page with **Print** and a way back:

```
Nile Clinic                                  Visit summary
12 Tahrir St, Giza            23 December 2026 at 01:30

Mona Ali · born 15 January 1990 · File no. 12
Dr Omar · Emergency

Diagnosis
Concussion

Notes
Rest for two days. Come back if ...

Corrected 24 December 2026 at 10:15 · Dr Omar
This replaces any earlier copy.

Doctor's signature and stamp: ____________________

This visit only.              Printed 24 December 2026
```

## Approaches considered

1. **The browser prints a page (chosen).** The smallest change: no server work, and "Save as PDF" comes
   with it. The access log can't tell that something was printed.
2. **The server makes a PDF, as for the patient's history.** The same look everywhere, and each file could be
   logged. It adds an endpoint, a limit and server load for a paper of one page.

## Rules

- **PRT-1 Who.** Doctors, on the visits they can read already. No new endpoint and no new permission.
- **PRT-2 Hidden visits (the owner's choice).** A visit hidden from the patient has no Print button, and its
  print address says that it can't be printed.
- **PRT-3 Withdrawn visits** can't be printed either. If only some versions were withdrawn, what stands prints.
- **PRT-4 One wording.** The newest wording that stands. When that is a correction, the paper says when and
  by whom, and that it replaces any earlier copy. The reason and the old wording are left out.
- **PRT-5 Reported visits.** When the patient reported the printed wording, one line says so, without
  details. A report by another patient, from before a wrong link was undone, isn't mentioned.
- **PRT-6 Left out:** the national ID (nobody stores it), passport number, phone and address of the patient.
  No patient name in the page's title, which browsers suggest as the file's name.
- **PRT-7 No name.** A file whose patient nobody knows prints "Name not known" and the file number.
- **PRT-8 Language.** The paper's own words follow the app's language. What the doctor wrote stays as
  written, in its own direction. Dates are Cairo time with Western digits.

## My calls

- The address is `/staff/patients/{id}/visits/{visitId}/print`. It holds internal numbers only.
- The page reads the file and the visits again when it opens, and once more on Print if it was open for over
  a minute, so it doesn't print old wording. Each time adds the usual two lines to the access log: the file
  was opened, and visits were read.
- Every page of a long note ends with the patient's name, the file number and the visit's date, so a loose sheet
  says whose it is.
- A linked emergency file has no Print button. Its visits print from the patient's own file, with their name;
  an old print address leads there.
- Each line of a note has its own direction, so an Arabic dose under an English line reads in the right order.
- The page header and the buttons don't print, on any staff page.
- The visit's doctor stands under the patient's name. If the first version was withdrawn, it is the doctor
  of the version that stands.
- The page's own margins stay, so the browser may add its own line with the date and the address. It can be
  switched off in the print window.

## Known limits

- The printed pages were checked in Chromium only. In a browser that doesn't repeat a table's foot, only the
  last page names the patient.
- A doctor can still print the whole patient file page from the browser's menu, hidden visits included.
  Nothing on a page can prevent that.
- The access log says that visits were read, not that one was printed.

## Texts

| Key | Arabic | English |
|---|---|---|
| `patients.visits.print` | اطبع | Print |
| `visitPrint.back` | ارجع لملف المريض | Back to the patient's file |
| `visitPrint.title` | ملخص الزيارة | Visit summary |
| `visitPrint.noName` | الاسم مش معروف | Name not known |
| `visitPrint.born` | مواليد {date} | born {date} |
| `visitPrint.corrected` | اتصحّحت {date} | Corrected {date} |
| `visitPrint.replaces` | النسخة دي بدل أي نسخة قبلها. | This replaces any earlier copy. |
| `visitPrint.reported` | المريض بلّغ عن مشكلة في الزيارة دي. | The patient reported a problem with this visit. |
| `visitPrint.signature` | توقيع وختم الدكتور | Doctor's signature and stamp |
| `visitPrint.only` | الورقة دي فيها الزيارة دي بس. | This visit only. |
| `visitPrint.printed` | اتطبعت {date} | Printed {date} |
| `visitPrint.cannot` | الزيارة دي مينفعش تتطبع | This visit can't be printed |
| `visitPrint.cannotBody` | ممكن تكون مخفية عن المريض، أو اتلغت، أو الرابط غلط. | It may be hidden from the patient or voided, or the link is wrong. |

"Diagnosis", "Notes" and "File no." use the words the patient's file has already.

## Tests that matter

- Hidden, withdrawn, someone else's or unknown visit: no button, and nothing of it on the print page.
- Corrected twice, and corrected with the last correction withdrawn: the right wording prints.
- Not a doctor: no button, and the address leads away without a request for visits.
- In a real browser: the printed pages as pictures, both languages, a short note and one of 10,000 characters.
