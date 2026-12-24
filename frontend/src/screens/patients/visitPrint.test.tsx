import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA, openAs, UNKNOWN } from './testKit';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const VISITS = '/api/v1/patients/41/visits';
const PAGE = '/staff/patients/41/visits/900/print';

/** 01:30 in Cairo on the 23rd, which is still the 22nd in UTC. */
const VISIT = {
  id: 900,
  patient_id: 41,
  doctor_name: 'Dr. Omar Sami',
  doctor_specialty: 'Emergency',
  visit_datetime: '2026-12-22T23:30:00Z',
  diagnosis: 'Concussion',
  notes: 'Rest for two days',
  patient_visible: true,
  created_at: '2026-12-22T23:31:00Z',
  amendments: [],
};

const correction = (id: number, diagnosis: string, createdAt: string, extra: Record<string, unknown> = {}) => ({
  id,
  doctor_name: 'Dr. Hana Adel',
  doctor_specialty: 'Neurology',
  visit_datetime: VISIT.visit_datetime,
  diagnosis,
  notes: `${diagnosis} notes`,
  amendment_reason: 'X-ray came back',
  created_at: createdAt,
  ...extra,
});
const FIRST = correction(901, 'Mild concussion', '2026-12-24T08:15:00Z');
const SECOND = correction(902, 'Skull fracture', '2026-12-25T08:15:00Z');
const VOIDED = { reason: 'wrong file', voided_at: '2026-12-26T09:00:00Z' };

function report(extra: Record<string, unknown> = {}) {
  return {
    state: 'DISPUTED',
    reason: 'ATTENDED_BUT_CONTENT_WRONG',
    detail: 'It was my left side',
    reviewed_at: '2026-12-23T09:00:00Z',
    answers: [],
    ...extra,
  };
}

const open = (visits: unknown[], path = PAGE, handlers: Record<string, Handler> = {}, locale: Locale = 'en') =>
  openAs(['DOCTOR'], path, { [VISITS]: () => json(200, visits), ...handlers }, locale);

const sheet = () => screen.findByRole('article', { name: 'Visit summary' });
const REPORTED = 'The patient reported a problem with this visit.';

const print = vi.fn();
beforeEach(() => {
  print.mockClear();
  vi.stubGlobal('print', print);
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('printing one visit', () => {
  it('prints a visit from the patient file', async () => {
    const { view } = open([VISIT], '/staff/patients/41');
    // In two steps: the first page of a file is slow to come up on a busy machine.
    await screen.findByRole('region', { name: 'Visits' });
    await userEvent.click(await screen.findByRole('link', { name: /^Print/ }));
    expect(view.path()).toBe(PAGE);

    const paper = await sheet();
    for (const text of [
      'Nile Family Clinic',
      'Giza',
      '23 December 2026 at 01:30',
      'Mona Ali',
      'born 15 January 1990',
      'File no. 12',
      'Dr. Omar Sami',
      'Emergency',
      'Concussion',
      'Rest for two days',
      "Doctor's signature and stamp",
      'This visit only.',
      `Printed ${formatDate(new Date().toISOString(), 'en')}`,
    ]) {
      expect(paper).toHaveTextContent(text);
    }
    expect(paper).not.toHaveTextContent('Corrected');
    expect(paper).not.toHaveTextContent(REPORTED);

    expect(print).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Print' }));
    expect(print).toHaveBeenCalledTimes(1);

    await userEvent.click(screen.getByRole('link', { name: "Back to the patient's file" }));
    expect(view.path()).toBe('/staff/patients/41');
  });

  it('names each Print link with its visit', async () => {
    open([VISIT, { ...VISIT, id: 899, visit_datetime: '2026-11-02T09:00:00Z' }], '/staff/patients/41');
    const names = (await screen.findAllByRole('link', { name: /^Print/ })).map((link) => link.getAttribute('aria-labelledby'));
    expect(names).toEqual(['visit-print-900 visit-when-900', 'visit-print-899 visit-when-899']);
  });

  it("leaves out the patient's phone, address and passport, and keeps the name out of the title", async () => {
    document.title = 'CarePath';
    open([VISIT], PAGE, {
      '/api/v1/patients/41': () =>
        json(200, { ...MONA, identifier_type: 'PASSPORT', passport_number: 'A1234567', address: '5 Haram St' }),
    });
    const paper = await sheet();
    for (const secret of ['01001234567', 'A1234567', '5 Haram St']) expect(paper).not.toHaveTextContent(secret);
    expect(document.title).toBe('CarePath');
  });

  it('has no Print on a hidden or a withdrawn visit', async () => {
    open(
      [
        VISIT,
        { ...VISIT, id: 800, diagnosis: 'Hidden one', patient_visible: false },
        { ...VISIT, id: 700, diagnosis: 'Withdrawn one', voided: VOIDED, review: report() },
      ],
      '/staff/patients/41',
    );
    expect(await screen.findAllByRole('article')).toHaveLength(3);
    const links = screen.getAllByRole('link', { name: /^Print/ });
    expect(links.map((link) => link.getAttribute('href'))).toEqual([PAGE]);
  });

  it('has no Print on a linked emergency file, whose visits print from the main one', async () => {
    openAs(['DOCTOR'], '/staff/patients/61', {
      '/api/v1/patients/61': () => json(200, { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } }),
      '/api/v1/patients/61/visits': () => json(200, [VISIT]),
    });
    expect(await screen.findByText('Concussion')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /^Print/ })).not.toBeInTheDocument();
  });

  const HIDDEN = { ...VISIT, patient_visible: false };
  const WITHDRAWN = { ...VISIT, voided: VOIDED, review: report(), amendments: [{ ...FIRST, voided: VOIDED, review: report() }] };
  it.each([
    ['a hidden visit', PAGE, [HIDDEN]],
    ['a withdrawn visit', PAGE, [WITHDRAWN]],
    ['a visit that is not in this file', '/staff/patients/41/visits/999/print', [VISIT]],
    ['a visit that is not a number', '/staff/patients/41/visits/abc/print', [VISIT]],
    ['a patient that is not a number', '/staff/patients/abc/visits/900/print', [VISIT]],
  ])('cannot print %s', async (_what, path, visits) => {
    open(visits, path);
    expect(await screen.findByRole('heading', { name: "This visit can't be printed" })).toBeInTheDocument();
    expect(screen.queryByText('Concussion')).not.toBeInTheDocument();
    expect(screen.queryByText('Mona Ali')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Print' })).not.toBeInTheDocument();
  });

  it("cannot print another clinic's patient", async () => {
    const gone: Handler = () => json(404, { code: 'PATIENT_NOT_FOUND', message: 'No such patient' });
    open([], PAGE, { '/api/v1/patients/41': gone, [VISITS]: gone });
    expect(await screen.findByRole('heading', { name: "This visit can't be printed" })).toBeInTheDocument();
  });

  it('prints the newest correction, and says that it replaces earlier copies', async () => {
    open([{ ...VISIT, amendments: [FIRST, SECOND] }]);
    const paper = await sheet();
    expect(paper).toHaveTextContent('Skull fracture notes');
    expect(paper).toHaveTextContent('Corrected 25 December 2026 at 10:15 · Dr. Hana Adel');
    expect(paper).toHaveTextContent('This replaces any earlier copy.');
    // The doctor who saw the patient stays the visit's doctor.
    expect(paper).toHaveTextContent('Dr. Omar Sami');
    for (const old of ['Concussion', 'Mild concussion', 'Rest for two days', 'X-ray came back']) {
      expect(paper).not.toHaveTextContent(old);
    }
  });

  it('prints the correction before it when the newest one was withdrawn', async () => {
    open([{ ...VISIT, amendments: [FIRST, { ...SECOND, voided: VOIDED, review: report() }] }]);
    const paper = await sheet();
    expect(paper).toHaveTextContent('Mild concussion notes');
    expect(paper).toHaveTextContent('Corrected 24 December 2026 at 10:15');
    expect(paper).not.toHaveTextContent('Skull fracture');
  });

  it('names the doctor of the version that stands when the first one was withdrawn', async () => {
    open([{ ...VISIT, voided: VOIDED, review: report({ reason: 'NOT_THIS_DOCTOR' }), amendments: [FIRST] }]);
    const paper = await sheet();
    expect(paper).toHaveTextContent('Dr. Hana Adel');
    expect(paper).not.toHaveTextContent('Dr. Omar Sami');
  });

  it('says that the patient reported the printed wording, without their words', async () => {
    open([{ ...VISIT, review: report() }]);
    const paper = await sheet();
    expect(paper).toHaveTextContent(REPORTED);
    expect(paper).not.toHaveTextContent('It was my left side');
    expect(paper).not.toHaveTextContent("what's written is wrong");
  });

  it.each([
    ['it was confirmed', { review: { ...report(), state: 'CONFIRMED', reason: null, detail: null } }],
    ['an older wording was reported', { review: report(), amendments: [FIRST] }],
    ['another patient reported it before a wrong link was undone', { review: report({ link_undone: true }) }],
  ])('says nothing of a report when %s', async (_when, extra) => {
    open([{ ...VISIT, ...extra }]);
    expect(await sheet()).not.toHaveTextContent(REPORTED);
  });

  it('prints a file without a name', async () => {
    openAs(['DOCTOR'], '/staff/patients/61/visits/900/print', {
      '/api/v1/patients/61/visits': () => json(200, [{ ...VISIT, notes: undefined }]),
    });
    const paper = await sheet();
    expect(paper).toHaveTextContent('Name not known');
    expect(paper).toHaveTextContent('File no. 30');
    expect(paper).not.toHaveTextContent('born');
    expect(within(paper).queryByRole('heading', { name: 'Notes' })).not.toBeInTheDocument();
  });

  it('keeps what the doctor wrote in its own direction', async () => {
    open([VISIT], PAGE, {}, 'ar');
    expect(await screen.findByText('Concussion')).toHaveAttribute('dir', 'auto');
    expect(screen.getByText('Rest for two days')).toHaveAttribute('dir', 'auto');
  });

  it("isn't for a receptionist", async () => {
    const { fetchMock, view } = openAs(['RECEPTIONIST'], PAGE);
    await waitFor(() => expect(view.path()).toBe('/staff/patients'));
    expect(requestsTo(fetchMock, VISITS)).toHaveLength(0);
  });

  it('prints a linked emergency file from the main one, with the patient name', async () => {
    const { view } = openAs(['DOCTOR'], '/staff/patients/61/visits/900/print', {
      '/api/v1/patients/61': () => json(200, { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } }),
      '/api/v1/patients/61/visits': () => json(200, [VISIT]),
      [VISITS]: () => json(200, [{ ...VISIT, from_file: { id: 61, file_no: 30 } }]),
    });
    const paper = await sheet();
    expect(paper).toHaveTextContent('Mona Ali');
    expect(paper).toHaveTextContent('File no. 12');
    expect(paper).not.toHaveTextContent('Name not known');
    expect(view.path()).toBe(PAGE);
  });

  describe('when the page was left open', () => {
    const openedAt = Date.now();
    const later = (minutes: number) => vi.spyOn(Date, 'now').mockReturnValue(openedAt + minutes * 60_000);
    const pressPrint = () => userEvent.click(screen.getByRole('button', { name: 'Print' }));

    it('reads the visit again before it prints', async () => {
      let visits: unknown[] = [VISIT];
      const { fetchMock } = open([], PAGE, { [VISITS]: () => json(200, visits) });
      await sheet();
      visits = [{ ...VISIT, amendments: [FIRST] }];
      const onPaper: (string | null)[] = [];
      print.mockImplementation(() => void onPaper.push(document.querySelector('.visit-sheet')!.textContent));

      later(5);
      await pressPrint();
      await waitFor(() => expect(print).toHaveBeenCalledTimes(1));
      expect(onPaper[0]).toContain('Mild concussion');
      expect(requestsTo(fetchMock, VISITS)).toHaveLength(2);
    });

    it('prints nothing when the visit was withdrawn meanwhile', async () => {
      let visits: unknown[] = [VISIT];
      open([], PAGE, { [VISITS]: () => json(200, visits) });
      await sheet();
      visits = [];
      later(5);
      await pressPrint();
      expect(await screen.findByRole('heading', { name: "This visit can't be printed" })).toBeInTheDocument();
      expect(print).not.toHaveBeenCalled();
    });

    it('does not print by itself after a failed read', async () => {
      let calls = 0;
      open([], PAGE, { [VISITS]: () => (++calls === 2 ? json(500, { code: 'INTERNAL_ERROR' }) : json(200, [VISIT])) });
      await sheet();
      later(5);
      await pressPrint();
      await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
      await sheet();
      expect(print).not.toHaveBeenCalled();
    });

    it('does not read again within a minute, so the access log gets no extra lines', async () => {
      const { fetchMock } = open([VISIT]);
      await sheet();
      await pressPrint();
      expect(print).toHaveBeenCalledTimes(1);
      expect(requestsTo(fetchMock, VISITS)).toHaveLength(1);
    });
  });

  it('ends every printed page with the name, the file number and the date', async () => {
    open([VISIT]);
    // Browsers repeat a table's foot on every page.
    expect((await sheet()).querySelector('tfoot')).toHaveTextContent('Mona Ali · File no. 12 · 23 December 2026 at 01:30');
  });

  // jsdom doesn't lay out or print, so these hold the rules that were checked on printed pages.
  // Not one block with `unicode-bidi: plaintext`: under an Arabic line, Chromium turned 40 - 20 - 10 into 10 - 20 - 40.
  it('gives each line of a note a block with its own direction, and keeps the empty ones', async () => {
    open([{ ...VISIT, notes: 'خد Prednisolone\n40 - 20 - 10\r\n\nReview' }]);
    const notes = within(await sheet()).getByText('40 - 20 - 10').parentElement!;
    const lines = [...notes.children];
    expect(lines.map((line) => line.textContent)).toEqual(['خد Prednisolone', '40 - 20 - 10', '', 'Review']);
    expect(lines.every((line) => line.tagName === 'DIV' && line.getAttribute('dir') === 'auto')).toBe(true);
    expect(lines[2].querySelector('br')).not.toBeNull();
  });

  describe('the style sheet', () => {
    const css = readFileSync('src/styles/admin.css', 'utf8');
    const printRules = css.slice(css.indexOf('@media print'));

    it('hides the header on staff pages only: on the portal it holds the patient name', () => {
      expect(printRules).toContain('.staff-shell > .app-header');
      expect(printRules).not.toMatch(/(^|[,{}]\s*)\.(app-header|admin-shell|admin-main)/m);
    });
    it('leaves the paper size to the clinic', () => {
      expect(css).not.toMatch(/@page[^}]*size:/);
    });
  });

  it('tries again after a failure', async () => {
    let calls = 0;
    open([], PAGE, { [VISITS]: () => (++calls === 1 ? json(500, { code: 'INTERNAL_ERROR' }) : json(200, [VISIT])) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await sheet()).toHaveTextContent('Concussion');
  });

  it('reads right to left in Arabic, with Western digits', async () => {
    open([{ ...VISIT, amendments: [FIRST] }], PAGE, {}, 'ar');
    const paper = await screen.findByRole('article', { name: 'ملخص الزيارة' });
    for (const text of [
      'توقيع وختم الدكتور',
      'الورقة دي فيها الزيارة دي بس.',
      'النسخة دي بدل أي نسخة قبلها.',
      'مواليد 15 يناير 1990',
      'ملف 12',
    ]) {
      expect(paper).toHaveTextContent(text);
    }
    expect(paper.textContent).not.toMatch(/[٠-٩]/);
    expect(screen.getByRole('button', { name: 'اطبع' })).toBeInTheDocument();
  });
});
