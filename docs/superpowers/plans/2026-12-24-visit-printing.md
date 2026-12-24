# Printing One Visit: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A doctor prints one visit of a patient as a clean paper.

**Architecture:** A new page in the clinic shell reads the file and its visits with the calls the patient's file uses, picks the wording that stands with `standing()`, and shows it as a sheet. The browser prints it; print rules in the style sheet leave out everything else. No backend change.

**Tech Stack:** React 18 + TypeScript + Vitest; Playwright's Chromium for the printed pages. Nothing new.

**Spec:** `docs/superpowers/specs/2026-12-24-visit-printing-design.md` (approved by the owner on 2026-12-24)

## Global Constraints

- Doctors only. No new endpoint; `docs/api/contract.txt` stays as it is.
- A visit hidden from the patient, or with every version withdrawn, never shows on the print page.
- No national ID, passport number, phone or address of the patient on the sheet. `document.title` stays "CarePath".
- Screen copy word for word from the spec's table, in both `ar` and `en`. CSP `'self'` only: no inline style or script.
- Dates through `formatDate` and `formatDateTime` (`src/lib/dates.ts`): Cairo time, Western digits.
- Commit trailer lines as in the branch's last commit. No model names in commits, code or the PR.

## Review Focus

1. **A note that runs over several pages:** no line is cut at a page's edge, and every page says whose it is. Checked on printed pages in Task 1.
2. **An English note on an Arabic paper, and the other way round:** each keeps its order and its side. Test and printed pages in Task 1.
3. **Several corrections, the newest one withdrawn:** the newest wording that stands prints, with its own date. Test in Task 1.
4. **A typed or old address** (hidden visit, another patient's visit, `abc`): "can't be printed", and nothing of the visit. Test in Task 1.
5. **A reload of the print page:** the clinic's name and the visit are still there. Test in Task 1.

---

### Task 1: The print page

**Files:**
- Create: `frontend/src/screens/patients/VisitPrintPage.tsx`
- Modify: `frontend/src/App.tsx`, `screens/patients/VisitsPanel.tsx`, `screens/patients/visitShared.ts`, `i18n/messages.ts`, `styles/admin.css`
- Test: create `frontend/src/screens/patients/visitPrint.test.tsx`

**Interfaces:**
- Consumes: `patientsApi.get(id)`, `visitsApi.list(patientId)`, `standing(visit)`, `useAuthLost()`, `useStaffSession().session.facility` (`name`, `address`), `StaffGate`, `openAs()` from `testKit.tsx`.
- Produces:
  - `printable(visit: Visit): Visit | Amendment | null` in `visitShared.ts`: the wording to print, or null when the visit is hidden or nothing stands.
  - route `/staff/patients/:id/visits/:visitId/print`, inside `StaffGate allow={['DOCTOR']}`.
  - `VisitPrintPage()`; the sheet is an `<article className="visit-sheet">` labelled by its "Visit summary" heading.

- [ ] **Step 1: Write the failing tests** in `visitPrint.test.tsx`, all through `openAs`:
  - `prints a visit`: from the file, the visit's Print link leads to `/staff/patients/41/visits/900/print`. The sheet has the clinic's name and address, "Mona Ali", "born 15 January 1990", "File no. 12", the doctor and specialty, date, diagnosis, notes, the signature line, "This visit only." and today's date. Pressing Print calls `window.print` once.
  - `leaves out what a paper doesn't need`: the file has a phone, address and passport number; none is on the page. `document.title` is "CarePath".
  - `has no Print on a hidden visit` and `on a withdrawn visit` and `on a linked emergency file`.
  - `can't print` for each of: a hidden visit, a withdrawn one, an id not in the list, `abc` as the visit, `abc` as the patient, a 404 `PATIENT_NOT_FOUND`. Expect "This visit can't be printed", no diagnosis, no Print button.
  - `prints the newest wording that stands`: corrections A then B gives B's text, "Corrected" with B's date and doctor, and "This replaces any earlier copy."; with B withdrawn it gives A. Neither the reason nor an older wording is on the page.
  - `says that the patient reported it`: only for a `DISPUTED` review of the printed wording; not when it was confirmed, not when an older wording was reported, not with `link_undone`. The patient's words aren't on the page.
  - `prints a file without a name`: "Name not known" and "File no. 30".
  - `keeps each text in its own direction`: diagnosis and notes have `dir="auto"`.
  - `isn't for a receptionist`: the address leads to `/staff`'s landing and no request for visits is made.
  - `tries again after a failure`: visits answer 500, then "Try again" shows the sheet.
  - `in Arabic`: the sheet has "ملخص الزيارة", "توقيع وختم الدكتور" and Western digits in its dates.
- [ ] **Step 2: Run them.** `cd frontend && npx vitest run src/screens/patients/visitPrint.test.tsx`. Expected: every test fails because there is no Print link or page. The three "has no Print" tests pass already: they prove something only once the first test passes, so check them again by removing the rule in Step 5.
- [ ] **Step 3: Implement** `printable()`, the page, the route, the texts and the link (a `Link` with the button's look in the visit's head, labelled with the visit's date as the Reply button is). The two reads run together; a number that isn't a positive whole one sends nothing.
- [ ] **Step 4: Print styles** in `admin.css`: `@page { size: A4; margin: 16mm; }`; under `@media print` the app header, banners and the page's tools are hidden and the shell loses its padding and background. The sheet is a table with `role="presentation"` whose `tfoot` holds the line that repeats on every page; the signature line doesn't break across pages.
- [ ] **Step 5: Run the page's tests, then break it on purpose:** drop the `patientVisible` rule, and take the first correction instead of the newest. Each must fail its tests. Put both back.
- [ ] **Step 6: Print it in a real browser.** The real app with made-up patients, Chromium's `page.pdf()`, each page looked at as a picture: Arabic and English; a short note, a note of 10,000 characters, an English note on an Arabic paper, a corrected and reported visit, a file without a name. Also the page on screen at 1280 and 390 px. If the last line doesn't repeat on every page, or a line is cut, fix that before going on.
- [ ] **Step 7: Commit** `feat(staff): doctors print one visit`

### Task 2: Documents, checks and pull request

**Files:**
- Modify: `docs/port/PORT-CHECKLIST.md` (the `PrintSummary` rows in the patients, visits and screens sections), `docs/superpowers/plans/2026-11-28-carepath-v1-roadmap.md` (A9 row links this plan; decision D24: doctors print one visit, never a hidden one), `README.md` (one line beside the patient file)

- [ ] **Step 1: Update the documents.** Commit `docs: one visit can be printed`.
- [ ] **Step 2: Run the full suites side by side:** `mvn -q verify`; `cd frontend && npm test && npm run typecheck && npm run build:live && npm run check:no-mock`. Expected: all pass, `docs/api/contract.txt` unchanged.
- [ ] **Step 3: Fresh review** of the whole range by a new reviewer agent, with the Review Focus above. Critical and Important findings are fixed test-first, then the suites run again.
- [ ] **Step 4: Push once and open a draft pull request** with the template's headings and every finding. It stays a draft until the owner asks.
