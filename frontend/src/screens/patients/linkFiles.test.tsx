import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA, MONA_SUMMARY, openAs, UNKNOWN } from './testKit';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const LINK = '/api/v1/patients/61/link';
const UNLINK = '/api/v1/patients/61/unlink';
const LINKED = { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } };
const NOTICE = 'This file has no ID yet. Add it when you have it.';
const CHANGED = 'Someone changed this file. Check it and try again.';
const SAME = 'Same person as another file?';

const dialog = () => within(screen.getByRole('dialog'));
const sent = (request: RequestInit) => JSON.parse(request.body as string);

beforeEach(() => {
  staffAuth.clear();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

describe('after an ID that is already here', () => {
  async function addKnownId(roles: string[], handlers: Record<string, Handler> = {}) {
    const out = openAs(roles, '/staff/patients/61', {
      '/api/v1/patients/61/identity': () => json(409, { code: 'PATIENT_EXISTS', match: MONA_SUMMARY }),
      ...handlers,
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Add ID' }));
    await userEvent.type(dialog().getByLabelText('National ID number'), '29001150100018');
    await userEvent.type(dialog().getByLabelText('Full name'), 'Mona Ali');
    await userEvent.type(dialog().getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Add ID' }));
    await dialog().findByText('This patient is already registered at this clinic (file no. 12).');
    return out;
  }

  it('a doctor lands on the question, with that name and number, and links on yes', async () => {
    const { fetchMock } = await addKnownId(['DOCTOR'], { [LINK]: () => json(200, LINKED) });
    await userEvent.click(dialog().getByRole('button', { name: SAME }));

    expect(screen.getByRole('dialog')).toHaveTextContent('Is this the same person as Mona Ali, file 12?');
    expect(dialog().getByText('Mona Ali').tagName).toBe('BDI');
    expect(
      dialog().getByText('The visits here will show in file 12. The patient can read them in the portal, except the ones hidden from them.'),
    ).toBeInTheDocument();
    expect(requestsTo(fetchMock, LINK)).toHaveLength(0);

    await userEvent.click(dialog().getByRole('button', { name: 'Yes, link them' }));
    expect(await screen.findByText('This file is linked to file 12. New visits go there.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, LINK).map(sent)).toEqual([{ main_patient_id: 41 }]);
  });

  it.each([[['NURSE']], [['RECEPTIONIST']]])('%s is told to ask a doctor', async (roles) => {
    await addKnownId(roles);
    expect(dialog().getByText('If this is the same person, ask a doctor to link the two files.')).toBeInTheDocument();
    expect(dialog().queryByRole('button', { name: SAME })).not.toBeInTheDocument();
  });
});

describe('after an ID that may be here under another one', () => {
  const PASSPORT = { ...MONA_SUMMARY, identifier_type: 'PASSPORT' };
  const WAITING = { id: 60, file_no: 29, identifier_type: 'NONE' };

  async function addNewId(roles: string[], candidates: object[]) {
    const out = openAs(roles, '/staff/patients/61', {
      '/api/v1/patients/61/identity': () => json(409, { code: 'POSSIBLE_DUPLICATE', candidates }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Add ID' }));
    await userEvent.type(dialog().getByLabelText('National ID number'), '29001150100018');
    await userEvent.type(dialog().getByLabelText('Full name'), 'Mona Ali');
    await userEvent.type(dialog().getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Add ID' }));
    await dialog().findByRole('checkbox', { name: 'This is a different person' });
    return out;
  }

  it('a doctor can say it is the same person, for a match that has an ID', async () => {
    const { fetchMock } = await addNewId(['DOCTOR'], [WAITING, PASSPORT]);
    expect(dialog().getByText('No ID yet')).toBeInTheDocument();
    await userEvent.click(dialog().getByRole('button', { name: `${SAME} Mona Ali` }));

    expect(screen.getByRole('dialog')).toHaveTextContent('Is this the same person as Mona Ali, file 12?');
    expect(requestsTo(fetchMock, LINK)).toHaveLength(0);
  });

  it('a nurse is told to ask a doctor', async () => {
    await addNewId(['NURSE'], [PASSPORT]);
    expect(dialog().getByText('If this is the same person, ask a doctor to link the two files.')).toBeInTheDocument();
    expect(dialog().queryByRole('button', { name: /^Same person/ })).not.toBeInTheDocument();
  });

  it('two files without an ID have nothing to link yet', async () => {
    await addNewId(['DOCTOR'], [WAITING]);
    expect(dialog().queryByRole('button', { name: /^Same person/ })).not.toBeInTheDocument();
  });
});

describe('linking by file number', () => {
  const found = (items: object[]): Handler => () => json(200, { items, truncated: false });

  async function openLink(handlers: Record<string, Handler>, locale: 'en' | 'ar' = 'en') {
    const out = openAs(['DOCTOR'], '/staff/patients/61', handlers, locale);
    await userEvent.click(await screen.findByRole('button', { name: locale === 'en' ? SAME : 'نفس الشخص في ملف تاني؟' }));
    return out;
  }
  async function find(number: string) {
    await userEvent.clear(dialog().getByLabelText('File number of the patient'));
    await userEvent.type(dialog().getByLabelText('File number of the patient'), number);
    await userEvent.click(dialog().getByRole('button', { name: 'Find' }));
  }

  it('is for doctors only', async () => {
    openAs(['NURSE'], '/staff/patients/61');
    expect(await screen.findByText(NOTICE)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: SAME })).not.toBeInTheDocument();
  });

  it('takes Arabic digits, says who it is, and links nothing before the yes', async () => {
    const { fetchMock } = await openLink(
      { '/api/v1/patients/search?file_no=12': found([MONA_SUMMARY]), [LINK]: () => json(200, LINKED) },
      'ar',
    );
    await userEvent.type(dialog().getByLabelText('رقم ملف المريض'), '١٢');
    await userEvent.click(dialog().getByRole('button', { name: 'دوّر' }));

    await waitFor(() => expect(screen.getByRole('dialog')).toHaveTextContent('ده نفس الشخص Mona Ali، ملف 12؟'));
    expect(requestsTo(fetchMock, LINK)).toHaveLength(0);
    await userEvent.click(dialog().getByRole('button', { name: 'أيوه، اربطهم' }));
    expect(await screen.findByText('الملف ده مربوط بملف 12. الزيارات الجديدة بتتسجّل هناك.')).toBeInTheDocument();
  });

  it("an unknown number, this file's own and a file without an ID can't be linked to", async () => {
    await openLink({
      '/api/v1/patients/search?file_no=999': found([]),
      '/api/v1/patients/search?file_no=30': found([{ id: 61, file_no: 30, identifier_type: 'NONE' }]),
      '/api/v1/patients/search?file_no=31': found([{ id: 62, file_no: 31, identifier_type: 'NONE' }]),
    });
    for (const number of ['999', '30', '31', 'abc', '01001234567']) {
      await find(number);
      expect(await dialog().findByText('No file with this number has an ID.')).toBeInTheDocument();
      expect(dialog().queryByRole('button', { name: 'Yes, link them' })).not.toBeInTheDocument();
    }
  });

  it.each(['PATIENT_FILE_LINKED', 'PATIENT_HAS_ID', 'PATIENT_LINK_NEEDS_ID'])('%s: says the file changed and reads it again', async (code) => {
    const { fetchMock } = await openLink({
      '/api/v1/patients/search?file_no=12': found([MONA_SUMMARY]),
      [LINK]: () => json(409, { code }),
    });
    await find('12');
    await userEvent.click(await dialog().findByRole('button', { name: 'Yes, link them' }));

    expect(await screen.findByText(CHANGED)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/patients/61')).toHaveLength(2);
  });
});

describe('a linked file', () => {
  const linked = { '/api/v1/patients/61': () => json(200, LINKED) };

  it('leads to the main file and takes nothing new', async () => {
    openAs(['DOCTOR'], '/staff/patients/61', linked);
    expect(await screen.findByText('This file is linked to file 12. New visits go there.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open file 12' })).toHaveAttribute('href', '/staff/patients/41');
    expect(await screen.findByText('No visits yet')).toBeInTheDocument();
    for (const name of ['Record visit', 'Add ID', SAME]) expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
    for (const text of [NOTICE, 'Portal access opens after the ID is added.', 'No ID yet']) {
      expect(screen.queryByText(text)).not.toBeInTheDocument();
    }
  });

  it('only a doctor can undo the link', async () => {
    openAs(['NURSE'], '/staff/patients/61', linked);
    expect(await screen.findByRole('link', { name: 'Open file 12' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Undo link' })).not.toBeInTheDocument();
  });

  it('after an undo it waits for an ID again', async () => {
    const { fetchMock } = openAs(['DOCTOR'], '/staff/patients/61', { ...linked, [UNLINK]: () => json(200, UNKNOWN) });
    await userEvent.click(await screen.findByRole('button', { name: 'Undo link' }));
    expect(dialog().getByText("The visits will leave file 12 and the patient's portal. They stay in this file.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, UNLINK)).toHaveLength(0);

    await userEvent.click(dialog().getByRole('button', { name: 'Undo link' }));
    expect(await screen.findByText(NOTICE)).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Record visit' })).toBeInTheDocument();
  });

  it('an undo that comes too late says the file changed and reads it again', async () => {
    let reads = 0;
    openAs(['DOCTOR'], '/staff/patients/61', {
      '/api/v1/patients/61': () => json(200, ++reads === 1 ? LINKED : UNKNOWN),
      [UNLINK]: () => json(409, { code: 'PATIENT_NOT_LINKED' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Undo link' }));
    await userEvent.click(dialog().getByRole('button', { name: 'Undo link' }));
    expect(await screen.findByText(CHANGED)).toBeInTheDocument();
    expect(screen.getByText(NOTICE)).toBeInTheDocument();
  });
});

describe('a page opened before someone linked the file', () => {
  const late = (code: string): Handler => () => json(409, { code });

  it('adding the ID says the file changed and reads it again', async () => {
    let reads = 0;
    openAs(['RECEPTIONIST'], '/staff/patients/61', {
      '/api/v1/patients/61': () => json(200, ++reads === 1 ? { ...UNKNOWN, full_name: 'Mona Ali', phone: '01001234567' } : LINKED),
      '/api/v1/patients/61/identity': late('PATIENT_FILE_LINKED'),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Add ID' }));
    await userEvent.type(dialog().getByLabelText('National ID number'), '29001150100018');
    await userEvent.click(dialog().getByRole('button', { name: 'Add ID' }));
    expect(await screen.findByText(CHANGED)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open file 12' })).toBeInTheDocument();
  });

  it('recording a visit says the file changed and keeps what was typed', async () => {
    openAs(['DOCTOR'], '/staff/patients/61', {
      '/api/v1/patients/61/visits': (body, init) => (init.method === 'POST' ? late('PATIENT_FILE_LINKED')(body, init) : json(200, [])),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Record visit' }));
    await userEvent.type(dialog().getByLabelText('Diagnosis'), 'Concussion');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    expect(await dialog().findByText(CHANGED)).toBeInTheDocument();
    expect(dialog().getByLabelText('Diagnosis')).toHaveValue('Concussion');
  });
});

describe('the main file', () => {
  it.each([
    ['en', 'Emergency file 30 is linked to this file.', 'Open file 30', 'From emergency file 30'],
    ['ar', 'ملف الطوارئ 30 مربوط بالملف ده.', 'افتح ملف 30', 'من ملف الطوارئ 30'],
  ] as const)('names the linked file and marks its visits, in %s', async (locale, line, open, from) => {
    const visit = (id: number, more: object) => ({
      id, visit_datetime: '2026-12-23T01:30:00+02:00', diagnosis: `visit ${id}`, patient_visible: true, created_at: '2026-12-23T01:30:00Z', amendments: [], ...more,
    });
    openAs(['DOCTOR'], '/staff/patients/41', {
      '/api/v1/patients/41': () => json(200, { ...MONA, linked_files: [{ id: 61, file_no: 30 }] }),
      '/api/v1/patients/41/visits': () => json(200, [visit(8, { from_file: { id: 61, file_no: 30 } }), visit(7, {})]),
    }, locale);

    expect(await screen.findByText(line)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: open })).toHaveAttribute('href', '/staff/patients/61');
    const visits = await screen.findAllByRole('article');
    expect(within(visits[0]).getByText(from)).toBeInTheDocument();
    expect(within(visits[1]).queryByText(from)).not.toBeInTheDocument();
  });
});

describe('a doctor whose licence is not verified', () => {
  const pending = { '/api/v1/me/licence': () => json(200, { status: 'PENDING' }) };

  it('has no Link and no Undo link', async () => {
    const first = openAs(['DOCTOR'], '/staff/patients/61', pending);
    await screen.findByText(NOTICE);
    expect(screen.getByRole('button', { name: 'Add ID' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: SAME })).not.toBeInTheDocument();
    first.view.unmount();

    openAs(['DOCTOR'], '/staff/patients/61', { ...pending, '/api/v1/patients/61': () => json(200, LINKED) });
    await screen.findByText('This file is linked to file 12. New visits go there.');
    expect(screen.queryByRole('button', { name: 'Undo link' })).not.toBeInTheDocument();
  });

  it('is told so when the server refuses', async () => {
    openAs(['DOCTOR'], '/staff/patients/61', {
      '/api/v1/patients/61': () => json(200, LINKED),
      [UNLINK]: () => json(403, { code: 'DOCTOR_NOT_VERIFIED' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Undo link' }));
    await userEvent.click(dialog().getByRole('button', { name: 'Undo link' }));
    expect(await dialog().findByRole('alert')).toHaveTextContent("Your licence isn't verified now.");
  });
});
