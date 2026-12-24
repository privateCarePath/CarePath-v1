# Patient PDF (A8) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A signed-in patient downloads their whole visit history as one PDF, in Arabic or English.

**Architecture:** Three parts. `pdf/` turns a document tree into PDF bytes and knows nothing about patients; the library sits behind the `PdfPrinter` interface. `HistoryDocument` lays the history out as that tree. `PortalHistoryService` reads the history in one snapshot, writes the access log, and prints after the transaction has ended. No table, no migration.

**Tech Stack:** Java 21, Spring Boot 3.5, `io.github.openhtmltopdf:openhtmltopdf-pdfbox` and `openhtmltopdf-rtl-support` 1.2.4 (new; LGPL 2.1+), PDFBox 3.0.8 (comes with them); React + TypeScript + Vitest.

**Spec:** `docs/superpowers/specs/2026-12-24-patient-pdf-design.md`

## Global Constraints

- Only the signed-in patient, for the account in the token. Staff and platform tokens: 403. Named in `AuthorizationCoverageTest`.
- No national ID in the PDF, its file name, a log, a URL or a `toString`. No clinical text in a log or a `toString` either: the library's own logging is off.
- The file is never stored: `Cache-Control: no-store`, nothing written to disk.
- One `PORTAL_EXPORT_HISTORY` row per linked file, in the same REPEATABLE_READ transaction as the read. Printing starts after that transaction has ended.
- Hidden, withdrawn and unlinked visits never reach the file. A history is never cut.
- Limits: 5 downloads per 10 minutes per account (Redis down: allowed); two files built at once, others wait up to 10 seconds; 1,000,000 characters at most.
- Dates are Cairo time with Western digits: "23 December 2026, 01:30" / "23 ديسمبر 2026، 01:30".
- Screen copy in both `ar` (Egyptian dialect) and `en`. CSP `'self'` only.
- After Task 3: `mvn -q -Dtest=ApiContractTest -Dcontract.update=true test`, never by hand.
- Commit trailer lines as in the repository's recent commits. No model names in commits, code or the PR.

One integration test runs with: `mvn -q -B -Dit.test=X -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false verify`

## Review Focus

1. **The patient signs out or leaves the page while the file is being made** (a shared phone): nothing is saved to that device afterwards. Test in Task 4.
2. **A double tap on the button:** one download, one of the five spent. Test in Task 4.
3. **Notes holding HTML, a web address, an emoji, control characters or a "write backwards" character:** printed as plain text in the right order, `[?]` for what can't be shown, nothing fetched. Test in Task 1.
4. **A correction whose original was withdrawn:** it stands as its own visit with its reason, and nothing of the original shows. Test in Task 2 and Task 3.
5. **The 15-minute sign-in ran out before the tap:** the download still works after a silent refresh. Test in Task 4.

---

### Task 1: Print Arabic and English

**Files:**
- Modify: `pom.xml` (the two dependencies, version in the property `openhtmltopdf.version`)
- Create: `src/main/resources/pdf/fonts/{IBMPlexSansArabic-Regular,IBMPlexSansArabic-Bold,IBMPlexSans-Regular}.ttf` and `OFL.txt`; `src/main/resources/pdf/history.css`; `src/main/java/com/carepath/pdf/{PdfPrinter,OpenHtmlPdfPrinter,PrintableText}.java`
- Test: `src/test/java/com/carepath/pdf/{PrintableTextTest,OpenHtmlPdfPrinterTest}.java`, helper `src/test/java/com/carepath/support/PdfTexts.java`

Fonts, unchanged from their owners: `raw.githubusercontent.com/google/fonts/main/ofl/ibmplexsansarabic/` (both Arabic files and `OFL.txt`) and `raw.githubusercontent.com/IBM/plex/master/packages/plex-sans/fonts/complete/ttf/IBMPlexSans-Regular.ttf`.

**Interfaces:**
- Produces:
  - `interface PdfPrinter { byte[] print(org.w3c.dom.Document page, boolean rightToLeft); boolean hasGlyph(int codePoint); }`
  - `@Component OpenHtmlPdfPrinter implements PdfPrinter`: thread-safe, one builder per call, font bytes and glyph tables read once at start-up.
  - `PrintableText.clean(String raw, IntPredicate hasGlyph): String`
  - `PdfTexts.of(byte[] pdf): String` (test): `PDFTextStripper` text, NFKC-normalised, runs of white space as one space; `PdfTexts.pages(byte[]): int`.

- [ ] **Step 1: Write the failing tests** in `PrintableTextTest`, with `hasGlyph` true below U+3000:

```java
assertThat(clean("a\u0000b\u202Ec\u200Fd")).isEqualTo("abcd");       // control and direction characters go
assertThat(clean("a\r\nb\tc\u00A0d")).isEqualTo("a\nb c d");
assertThat(clean("ok 😀👍 end")).isEqualTo("ok [?] end");             // one mark for a run of them
assertThat(clean("👨‍👩‍👧")).isEqualTo("[?]");                             // joined emoji
assertThat(clean("مُحَمَّد β ≥ 38°")).isEqualTo("مُحَمَّد β ≥ 38°");
assertThat(clean(null)).isEmpty();
```

- [ ] **Step 2: Write the failing tests** in `OpenHtmlPdfPrinterTest`, each printing a small document built with the DOM:
  - `arabicLettersAreJoined`: "ارتجاج" printed; the raw glyph text of the page (stripper output **before** NFKC) holds characters in U+FE70–U+FEFC, and `PdfTexts.of` contains "ارتجاج".
  - `mixedLines_keepNumbersAndLatin`: "الأدوية: Paracetamol 500mg (3 مرات)" gives a text holding "Paracetamol 500mg", "3" and "مرات".
  - `greekAndSymbols_arePrinted`: "β-blocker μg ↑ ≥ °" comes back whole, in regular and in bold; `hasGlyph` is true for each of them and false for 😀.
  - `onlyBundledFonts_areEmbedded`: every font in the PDF is embedded and its name contains "IBMPlexSans".
  - `nothingIsFetched`: a document with `<img src="http://127.0.0.1:{port}/x.png">` and `<img src="file:///etc/hostname">`, against a `ServerSocket` opened by the test: it prints, no connection arrives (`accept` with a 500 ms timeout throws), and the PDF holds no image.
  - `aNoteWithoutSpaces_wraps`: 10,000 "W" print on more than one page in under 10 seconds.
  - `twoAtOnce_giveTheSameText`: two threads, one Arabic and one English document, each text as when printed alone.
- [ ] **Step 3: Run** `mvn -q -B -Dtest='PrintableTextTest,OpenHtmlPdfPrinterTest' test`. Expected: compile errors, the classes don't exist.
- [ ] **Step 4: Implement.** `clean`: `\r\n` and `\r` become `\n`, tab and U+00A0 become a space; characters of the Unicode categories Cc (other than `\n`), Cf, Cs, Co and Cn are dropped, and so are variation selectors; a run of characters without a glyph becomes one `[?]`. Printer settings that the tests don't determine: `useFastMode`, `ICUBidiSplitterFactory`, `ICUBidiReorderer`, `useExternalResourceAccessControl((uri, type) -> false, …)` for both priorities, `XRLog.setLoggingEnabled(false)`, families "Plex Arabic" (400, 700) and "Plex" (400) as subsets. The style sheet is read from the class path and put into the document's `<style>` as text. `body { font-family: 'Plex Arabic', 'Plex' }`, 11 pt, line height 1.6, A4 with 18 mm margins.
- [ ] **Step 5: Run the same command.** Expected: exit 0.
- [ ] **Step 6: Look at it.** Print one page in each language with a mixed note, brackets, "120/80", a list of names in both scripts, tashkeel, and a note that crosses a page; turn it into pictures with `pdftoppm -r 110 -png` and read them. Expected: letters joined, brackets and numbers in place, no overlap. **If Arabic doesn't read correctly, stop and go back to the owner.**
- [ ] **Step 7: Commit** `feat(pdf): print Arabic and English pages`

### Task 2: The history's page

**Files:**
- Create: `src/main/java/com/carepath/pdf/{HistoryDocument,HistoryLabels,PdfLanguage}.java`, `src/main/java/com/carepath/portal/PortalHistory.java`
- Modify: `src/main/resources/pdf/history.css`
- Test: `src/test/java/com/carepath/pdf/{HistoryDocumentTest,HistoryLabelsTest}.java`

**Interfaces:**
- Consumes: `PdfPrinter`, `PrintableText.clean`; the existing records `PortalVisitResponse`, `PortalCorrection`, `PortalReview`, `PortalAnswer`.
- Produces:
  - `enum PdfLanguage { AR, EN }` with `boolean rightToLeft()`
  - `record PortalHistory(String patientName, LocalDate birthDate, int clinics, List<PortalVisitResponse> visits)`: visits newest first, with notes, none withdrawn; `toString` prints only the number of visits.
  - `HistoryDocument.of(PortalHistory history, PdfLanguage language, LocalDate today, IntPredicate hasGlyph): org.w3c.dom.Document`

Labels (exact copy):

| Label | English | Arabic |
|---|---|---|
| copy | Patient's copy · {date} | نسخة المريض · {date} |
| born | born {date} | مواليد {date} |
| counts | {n} visit(s) · {m} clinic(s), "1 visit" when one | عدد الزيارات: {n} · عدد العيادات: {m} |
| notes | Notes | ملاحظات |
| corrected | Corrected | تصحيح |
| correction reason | Reason for the correction | سبب التصحيح |
| reported | The patient reported a problem with this visit | المريض بلّغ عن مشكلة في الزيارة دي |
| answered | The clinic answered | العيادة ردّت |
| nothing | No visits to show yet. | لسه مفيش زيارات تتعرض. |
| not covered | Visits only. Allergies, medicines and test results are not listed here. | الملف ده فيه الزيارات بس. الحساسية والأدوية ونتايج التحاليل مش مكتوبة هنا. |
| page | Page {i} of {n} | صفحة {i} من {n} |

The four report reasons use the words of `portal.review.reason.*` in `frontend/src/i18n/messages.ts`.

- [ ] **Step 1: Write the failing tests** in `HistoryDocumentTest`. Each prints through `OpenHtmlPdfPrinter` and reads `PdfTexts.of`:
  - `english_showsEachPart`: Mona Ali, born 1990-01-15; one visit at 2026-12-22T23:30Z, "Nile Clinic", "Dr Omar", "Emergency", "Concussion", notes "Rest"; today 2026-12-24. The text contains "Patient's copy · 24 December 2026", "born 15 January 1990", "1 visit · 1 clinic", "23 December 2026, 01:30", each of the visit's texts, the "not covered" line and "Page 1 of 1".
  - `arabic_isRightToLeft_withArabicLabels`: the root has `dir="rtl"` and `lang="ar"`; the text contains "نسخة المريض", "عدد الزيارات: 1" and "ديسمبر".
  - `aReportedVersion_isPrintedInFull_withBothSides`: diagnosis and notes are there, then "The patient reported a problem with this visit", "I was there, but what's written is wrong", the patient's words, "The clinic answered" and the answer, in that order.
  - `aReportOnACorrection_sitsUnderThatCorrection`: visit, correction, report note, in that order.
  - `anAnswerWithoutText_showsItsDate`: a `CORRECTION` answer with a null body prints "The clinic answered" with its date and no "null".
  - `aConfirmedVisit_hasNoMark`: state CONFIRMED adds nothing to the text.
  - `aCorrectionStandingAlone_showsItsReason`: `correctionReason` set on the visit prints "Reason for the correction".
  - `clinicText_isTextOnly`: diagnosis `<b>x</b> & <script>` comes back as written, and the tree has no `b` or `script` element.
  - `writtenText_keepsItsOwnDirection`: every element that holds text from a clinic or the patient has `dir="auto"`.
  - `missingParts_leaveNoGap`: no name, birth date, doctor specialty, diagnosis or notes: no "null", no "born", no doubled " · ".
  - `noVisits_saysSo`: the text contains "No visits to show yet." and the "not covered" line.
- [ ] **Step 2: Write the failing test** `HistoryLabelsTest.theReasons_matchThePortal`: read `frontend/src/i18n/messages.ts`; for each `DisputeReason`, its Arabic and English label each stand on a `'portal.review.reason.<NAME>'` line.
- [ ] **Step 3: Run** `mvn -q -B -Dtest='HistoryDocumentTest,HistoryLabelsTest' test`. Expected: compile errors.
- [ ] **Step 4: Implement** with DOM calls only (`createElement`, `setTextContent`); every text from a clinic or the patient goes through `PrintableText.clean`. The page number is a running element at the bottom (`position: running(foot)`, `content: element(foot)`, counters in `:before`): the library prints Arabic backwards when it stands in a `content:` string. A visit's first line stays with what follows (`page-break-after: avoid`); long notes may break across pages.
- [ ] **Step 5: Run the same command.** Expected: exit 0. Look at one page per language as in Task 1.
- [ ] **Step 6: Commit** `feat(pdf): lay out the visit history`

### Task 3: The download (API)

**Files:**
- Create: `src/main/java/com/carepath/portal/PortalHistoryService.java`, `src/main/java/com/carepath/portal/PatientOnFile.java`
- Modify: `portal/PortalVisitService.java`, `web/PortalController.java`, `repository/PatientAccountLinkRepository.java`, `audit/AuditAction.java`, `service/DomainError.java`, `security/{CarePathSecurityProperties,RateLimitPolicy}.java` (the bucket, and its row in the table comment), `docs/api/contract.txt` (generated)
- Test: `src/test/java/com/carepath/web/PortalHistoryPdfIT.java`, `src/test/java/com/carepath/portal/PortalHistoryServiceTest.java`, `security/AuthorizationCoverageTest.java`

**Interfaces:**
- Consumes: Tasks 1 and 2.
- Produces:
  - `GET /api/v1/portal/history.pdf?lang=AR|EN`: 200 `application/pdf`, `Content-Disposition: attachment; filename="carepath-visits-<Cairo date>.pdf"`, `Cache-Control: no-store`. `lang` missing: Arabic; any other value: 400 `INVALID_PARAMETER`.
  - `PortalVisitService.history(long accountId): PortalHistory`: in its `snapshot`, logs `PORTAL_EXPORT_HISTORY` for `links.findActiveFiles`, leaves out withdrawn entries, counts the clinics of the visits by facility id. More than 1,000,000 characters of diagnosis, notes, reasons, report words and answers together: `PORTAL_HISTORY_TOO_LONG`, thrown inside the transaction so that no row stays. Doesn't spend from `portal-visits-account`.
  - `PatientAccountLinkRepository.findPatientOnFile(accountId): Optional<PatientOnFile>` with `getFullName()`, `getBirthDate()`, from the newest linked file, same order as `findPatientName`.
  - `PortalHistoryService.pdf(long accountId, PdfLanguage language): byte[]`, `@PreAuthorize("hasRole('PATIENT')")`. Order: spend one of `portal-pdf-account` (5 per 10 minutes, `FailMode.OPEN`, property `portalPdfAccount`), take one of two places (wait at most 10 seconds), read, print, give the place back in `finally`.
  - `DomainError`: `PORTAL_PDF_RATE_LIMITED` 429, `PORTAL_PDF_BUSY` 503, `PORTAL_HISTORY_TOO_LONG` 409.

- [ ] **Step 1: Write the failing tests** in `PortalHistoryPdfIT`, with the set-up of `PortalVisitsIT`:
  - `theFile_holdsEveryLinkedClinicsVisits_newestFirst_withNotes`: two clinics, one correction; headers as above; the texts in order.
  - `hiddenWithdrawnAndUnlinkedVisits_areLeftOut`: one hidden, one voided unreported, one reported then voided, one at an unlinked clinic, one linked then unlinked: none of their diagnoses is in the text.
  - `aWithdrawnOriginal_leavesOnlyItsCorrection`: the correction and its reason are there, the original's diagnosis isn't.
  - `aReportedVisit_showsTheReportAndTheReply`.
  - `anEmergencyVisit_ofALinkedFile_isIncluded`, with the set-up of `PortalLinkedFileIT`.
  - `anotherPatientsVisits_areNotThere`.
  - `eachDownload_isLoggedOncePerLinkedFile`: `portal.auditRows(atA, "PORTAL_EXPORT_HISTORY")` is 1 at each linked clinic and 0 at an unlinked one, also for a history without visits.
  - `noIdNumber`: neither the text nor the raw bytes nor the headers hold the national ID.
  - `staffAndPlatformTokens_are403`, `noToken_is401`, `anUnknownLanguage_is400`.
  - `theSixthDownload_is429_andLeavesNoRow`, and reading visits still works after it.
  - `aRefusal_isJson`: with `Accept: application/pdf, application/json`, the 429 carries `code` in a JSON body.
  - `tooLong_is409_andLeavesNoRow`: 101 visits with 10,000 characters of notes each, added by SQL.
- [ ] **Step 2: Write the failing tests** in `PortalHistoryServiceTest`, with a `PdfPrinter` that waits on a latch:
  - `aThirdDownload_waitsThenIsBusy`: two hold the places; the third gets `PORTAL_PDF_BUSY`, and nothing was read for it. The wait is a constructor argument (100 ms here, 10 seconds from Spring).
  - `aFailedPrint_givesThePlaceBack`: the printer throws twice, then prints; the third call succeeds.
  - `printing_runsOutsideATransaction`: the printer records `TransactionSynchronizationManager.isActualTransactionActive()`; it is false.
- [ ] **Step 3: Run** both (`-Dtest=PortalHistoryServiceTest` and the IT command). Expected: compile errors, then 404 for the route.
- [ ] **Step 4: Implement**, name the route in `AuthorizationCoverageTest`, regenerate the contract.
- [ ] **Step 5: Run** both again plus `PortalVisitsIT`, `PortalLinkedFileIT`, `AuthorizationCoverageTest`, `ApiContractTest`. Expected: exit 0; the contract's diff is this endpoint, its enum and three codes.
- [ ] **Step 6: Commit** `feat(portal): download the visit history as a PDF`

### Task 4: The button

**Files:**
- Create: `frontend/src/screens/portal/HistoryDownload.tsx`, `frontend/src/lib/saveFile.ts`
- Modify: `frontend/src/api/{http,portal}.ts`, `frontend/src/screens/portal/PortalVisits.tsx`, `frontend/src/i18n/messages.ts`, `frontend/src/test-backend.ts` (an answer with bytes)
- Test: `frontend/src/screens/portal/historyDownload.test.tsx`

**Interfaces:**
- Consumes: the endpoint and codes of Task 3.
- Produces:
  - `requestFile(path: string, opts?: RequestOptions): Promise<{ blob: Blob; name: string }>` in `http.ts`: the same token, one refresh on 401 and errors as `request`; `Accept: application/pdf, application/json`; 60 seconds for the whole download, body included; `name` from `Content-Disposition`.
  - `portalApi.historyPdf(locale: Locale)`, `saveFile(blob: Blob, name: string): void` (object URL, `<a download>`, URL released after a minute).
  - `<HistoryDownload />`, above the list in `PortalVisits`, when at least one visit isn't withdrawn.

| Key | English | Arabic |
|---|---|---|
| `portal.pdf.download` | Download PDF | نزّل PDF |
| `portal.pdf.hint` | All your visits in one file, to show to any doctor. | كل زياراتك في ملف واحد، توريه لأي دكتور. |
| `portal.pdf.busy` | Preparing your file… | بنجهّز الملف… |
| `portal.pdf.done` | Your file is downloaded. | الملف نزل. |
| `portal.pdf.rateLimited` | You downloaded this file several times. Try again in 10 minutes. | نزّلت الملف كذا مرة. جرّب تاني بعد 10 دقايق. |
| `portal.pdf.serverBusy` | We're preparing other files right now. Try again in a minute. | بنجهّز ملفات تانية دلوقتي. جرّب تاني بعد دقيقة. |
| `portal.pdf.tooLong` | Your history is too long for one file. Ask your clinic for a copy. | سجلك أطول من إنه يتحط في ملف واحد. اطلب نسخة من عيادتك. |

- [ ] **Step 1: Write the failing tests**, with `saveFile` mocked:
  - `downloads in the portal's language`: Arabic asks for `?lang=AR`, English for `?lang=EN`; `saveFile` gets the bytes and `carepath-visits-2026-12-24.pdf`; "Your file is downloaded." is announced (`role="status"`).
  - `is not there without visits`: an empty list, and a list with only withdrawn visits.
  - `a double click asks once`: the button is disabled and reads "Preparing your file…" while waiting.
  - `saves nothing after the patient has left or signed out`: unmount, then answer; sign out, then answer; `saveFile` isn't called.
  - `refreshes an expired sign-in once`: 401, refresh 200, then the file.
  - `each refusal has its line`: 429, 503 `PORTAL_PDF_BUSY`, 409, no network, 500; the button works again after each.
  - `a session that is over goes to sign-in`: 401 and the refresh refused.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/screens/portal/historyDownload.test.tsx`. Expected: FAIL, the module doesn't exist.
- [ ] **Step 3: Implement.** Existing button and note classes; no inline style.
- [ ] **Step 4: Run** `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: exit 0.
- [ ] **Step 5: Commit** `feat(portal): a button to download the history`

### Task 5: Documents, full checks, fresh review

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (§10 ported, Unknown #10 closed), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (A8 done, decision D21: what the file holds, the library, the limits), `docs/LATER.md` if a minor point stays open

- [ ] **Step 1: Update the documents.**
- [ ] **Step 2: Run everything:** backend `mvn -q verify`, all integration tests in alphabetical and reverse order, and the frontend command of Task 4. Expected: exit 0 each.
- [ ] **Step 3: Check it in the production image.** Build `deploy/server/backend.Dockerfile`, start it with 768 MB, a Postgres and a Redis; download a normal history, and two histories just under 1,000,000 characters at the same time. Expected: 200 for all three, the container still up, each long file in under 45 seconds, and no visit text or name in the container's log.
- [ ] **Step 4: Check it in the browser** under the production CSP: the portal in Arabic and English at 1280 and 390 wide; idle, busy, done and refused; a real download whose file opens. Expected: no CSP message in the console, nothing overflows.
- [ ] **Step 5: Commit, push**, and update the pull request's text.
- [ ] **Step 6: Fresh review** of the whole range on the most capable model with `requesting-code-review/code-reviewer.md` and the Review Focus above. Fix Critical and Important findings test-first, list the rest in "Fresh review".
