# Patient PDF: design

Approved by the owner on 2026-12-23 ("Approve PDF design"), who also chose that a visit the patient
reported is shown with a note ("Show it with a note"). What I filled in is under **My calls**. A
try-out of the library after the approval changed three of them, listed under **After the try-out**.

Roadmap phase A8. It closes Unknown #10 of the port checklist (Arabic in the PDF).

## Why

Patients read their visits in the portal, but a doctor who doesn't use CarePath can't. A file the
patient can show, send or print carries the history to that doctor. The old system had such a PDF and
printed every Arabic letter as "?".

## Goals

- A patient downloads their whole visit history as one file, in one step.
- It reads correctly in Arabic and English, on a phone and on paper.
- A doctor who has never seen CarePath understands what it covers and what it leaves out.

## Non-goals

- One visit at a time, or a choice of dates or clinics.
- A PDF made by the clinic's staff.
- A signature, stamp or QR code that proves where the file came from.
- Allergies, medicines, lab results and scans: CarePath-v1 doesn't hold them.

## Anti-goals

- A copy of the file kept on the server or in a log.
- A visit that disappears because the patient disagrees with it.
- A doctor who reads "no allergies" where nobody was asked.
- A history cut short without saying so.

## What people see

On the portal home, above the visits: **Download PDF** (نزّل PDF). It isn't there while there are no
visits. The file, in English; the Arabic one is the same, right to left:

```
CarePath                            Patient's copy · 24 December 2026
Mona Ali · born 15 January 1990
3 visits · 2 clinics

23 December 2026, 01:30 · Nile Clinic · Dr Omar, Emergency
Concussion
Notes: ...
  Corrected 24 December 2026, 10:15 · Dr Omar
  ...          Reason: X-ray came back
  The patient reported a problem with this visit
  I was there, but what's written is wrong. "..."
  The clinic answered, 25 December 2026: ...

Visits only. Allergies, medicines and test results are not listed here.
                                                            Page 1 of 2
```

## Approaches considered

1. **The server builds it from HTML with openhtmltopdf (chosen).** Free, maintained, and works out
   right-to-left order and joined letters. The layout is ordinary HTML and CSS. It adds a library and
   the font files to the backend.
2. **The server draws it with PDFBox alone.** One library fewer, but PDFBox doesn't join Arabic
   letters, so we would write the joining, line breaking and page breaking ourselves.
3. **The browser's "Save as PDF".** Nothing to add, but it takes several steps on a phone, looks
   different in each browser, and can't be limited or logged as a download.

## Rules

- **PDF-1 Who.** Only the signed-in patient, for their own account. The account comes from the token.
  Staff and platform tokens are refused.
- **PDF-2 What.** The visits the portal shows, from every clinic linked now, newest first, with full
  notes. Corrections sit under the visit they correct, with their reason. Emergency visits linked to
  the patient's file are included.
- **PDF-3 Left out.** Visits a doctor hid, and visits or versions a clinic withdrew.
- **PDF-4 Reported visits (the owner's choice).** A reported version is printed in full with the note,
  the reason, the patient's own words and the clinic's answers.
- **PDF-5 No ID number,** and none in the file's name. The file shows the patient's name and, when the
  clinic has it, the birth date.
- **PDF-6 What it doesn't cover** is written at the end of the file.
- **PDF-7 Language.** The labels follow the portal's language. What a clinic or the patient wrote stays
  as written, each piece kept in its own direction.
- **PDF-8 Not stored.** It is made on request, sent with `no-store`, and kept nowhere.
- **PDF-9 Logged.** Each download writes one access-log row per linked file (`PORTAL_EXPORT_HISTORY`),
  in the same transaction as the read. If the row can't be written, there is no file.
- **PDF-10 Limited.** Downloads per patient are limited, apart from ordinary reads.

## My calls

- The address is `GET /api/v1/portal/history.pdf?lang=AR|EN`, as in the old system plus the language.
  A missing `lang` means Arabic, and any other value is a 400.
- Name and birth date come from the newest linked clinic's file, as the name on the portal home does.
- Dates are Cairo time with Western digits, as on the portal.
- A visit the patient confirmed gets no mark. It would suggest that the others are in doubt.
- With no visits the API still returns a file that says so.
- The file is called `carepath-visits-2026-12-24.pdf`. A patient's name in a file name can show up in
  chats and download lists.
- Limit: 5 downloads in 10 minutes per account (429). With Redis down, downloads still work, as reads do.
- Building the file takes memory, so one server builds two at a time. Others wait up to 10 seconds and
  then get "try again" (503). Building starts after the database transaction ends, so it never holds a
  connection.
- No limit on the number of visits. See **After the try-out** for the one limit on size.
- Text from clinics and patients is escaped, characters a PDF can't hold are dropped, and a character
  the fonts lack, such as an emoji, prints as `[?]`. The builder may load nothing by address: only the
  bundled font files.
- Font: IBM Plex Sans Arabic, regular and bold, which the portal already uses. Its licence (OFL) allows
  embedding, and it has every joined letter shape: checked in the font file on 2026-12-23.
- The library's licence is LGPL 2.1 or later. We use it unchanged, which leaves our code as it is.

## After the try-out (2026-12-23)

A throwaway test printed Arabic, mixed lines, brackets, numbers and long notes correctly, also on the
production base image. It changed three things:

- **A character the fonts lack prints as `[?]`, not as a box.** The fonts have no box, and the library
  prints "#", which doctors also write for "fracture".
- **A third font file, IBM Plex Sans,** for Greek letters ("β-blocker", "μg"), which the Arabic font
  lacks. Same licence.
- **A history of more than 1,000,000 characters is refused** with a clear message, never cut. That is
  about 500 pages. Running out of memory would stop the server for every clinic. Measured: 346 pages in
  under 80 MB and 8 seconds, 1,376 pages in under 300 MB and 23 seconds.
- **Line breaks count too (found while testing the finished feature).** A history made almost only of line
  breaks stayed under the limit above, needed thousands of pages and stopped the server. So a history also
  has a limit on its lines and on its switches between Arabic and Latin: about 50,000 lines. At both limits
  together, one file takes at most about 2,400 pages and 200 MB. Ordinary notes take about 10 seconds;
  letters written in turn from both scripts, without a space, can take minutes.

## After the fresh review (2026-12-24)

- A field that holds only invisible characters is left out with its label. It used to stop the whole file.
- Bullets and arrows the fonts lack print as "•" and "→". "[?] Diabetes" would read as a suspected diagnosis.
  When `[?]` is still needed, a line at the end of the file explains it.
- Every kind of line break and space keeps words and numbers apart. Before, a rare one joined "5" and "10".

## After the code and security review (2026-12-24)

- **A print stops after 40 seconds** and answers like a history that is too long. The browser and the web
  server give up at 60. Nothing stopped a print before, so one could keep a place for minutes.
- **Endless text that switches between Arabic and Latin** gets a line break after every 100 switches without
  a space. The library measured such a text again for every line: nine notes of 10,000 characters took more
  than 150 seconds and now take 7.
- **One patient takes one place at most.** A second download while the first is still being made is refused
  (`PORTAL_PDF_IN_PROGRESS`). Before, one patient could hold both places.
- **A "busy" answer no longer uses up a download.** The place comes first, then the allowance.
- **A fourth font, DejaVu Sans,** has the boxes, crosses, bullets and arrows the others lack, so these print as
  the doctor typed them. The stand-ins above stay for Word's own symbol characters. Its licence allows
  embedding it (`DejaVu-LICENSE.txt`). A few rare signs whose mirror image it lacks stay `[?]`, because in
  Arabic text the library would print them as "#".
- **The web server never writes an API answer to its disk.** Since the small fixes, neither a request: a long
  Arabic visit note was.
- **Every page after the first has the patient's name and birth date at the top** (small fixes), so a loose
  sheet says whose it is. The first page has them as its title.

## First step, and when to stop

The first task prints one page with joined Arabic, Arabic and English in one line, numbers, brackets
and a long note that breaks across lines and pages, and looks at it as a picture. If it doesn't read
correctly, the work stops and comes back to the owner.

Known limit: vowel marks (tashkeel) may sit slightly off their letters. Clinic notes rarely use them.

## Tests that matter

- Another account, another clinic, a removed link, a hidden visit, a withdrawn version: none of them
  reaches the file.
- Text read back from the PDF: names, notes, corrections, the report note, the footer.
- Staff token refused; the row in the access log at each clinic; the limit; two at once.
- Clinic text with HTML, a web address, control characters and very long words.
- The button in both languages, at phone and desktop width: working, limited, busy, failed.
- The file opened from the production image, which has fewer system fonts than a developer's machine.
