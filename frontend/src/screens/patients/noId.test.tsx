import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA, MONA_SUMMARY, NO_ACCESS, openAs, UNKNOWN, WAITING_PATH } from './testKit';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const NID = '29001150100018'; // 15 Jan 1990, male
const MINOR_NID = '31001150100018'; // 15 Jan 2010
const IDENTITY = '/api/v1/patients/61/identity';

const sent = (request: RequestInit) => JSON.parse(request.body as string);
const dialog = () => within(screen.getByRole('dialog'));
const row = (id: number, fileNo: number, more: object = {}) => ({ id, file_no: fileNo, created_at: '2026-12-23T01:30:00Z', ...more });

beforeEach(() => {
  staffAuth.clear();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

describe('opening a file without an ID', () => {
  /** The list and the opening share one path: GET reads, POST opens. */
  const opening = (answer: Handler): Handler => (body, init) =>
    init.method === 'POST' ? answer(body, init) : json(200, { items: [], total: 0 });
  const posts = (fetchMock: ReturnType<typeof openAs>['fetchMock']) =>
    requestsTo(fetchMock, WAITING_PATH).filter((r) => r.method === 'POST');

  async function openForm(answer: Handler = () => json(201, UNKNOWN), locale: 'en' | 'ar' = 'en') {
    const out = openAs(['DOCTOR'], '/staff/patients', { [WAITING_PATH]: opening(answer) }, locale);
    await userEvent.click(await screen.findByRole('button', { name: locale === 'en' ? 'No ID on hand' : 'مفيش إثبات معاه' }));
    return out;
  }

  it.each([[['DOCTOR']], [['NURSE']]])('%s can open one', async (roles) => {
    openAs(roles, '/staff/patients');
    expect(await screen.findByRole('button', { name: 'No ID on hand' })).toBeInTheDocument();
  });

  it('reception cannot', async () => {
    openAs(['RECEPTIONIST'], '/staff/patients');
    expect(await screen.findByRole('button', { name: 'New patient' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'No ID on hand' })).not.toBeInTheDocument();
  });

  it('an empty form opens a file', async () => {
    const { fetchMock, view } = await openForm();
    expect(dialog().getByText('Fill in what you know, or nothing. You can add the ID later.')).toBeInTheDocument();
    expect(dialog().getByText("If you know the patient is under 21, they can't be registered during the Beta.")).toBeInTheDocument();
    await userEvent.click(dialog().getByRole('button', { name: 'Open file' }));

    await waitFor(() => expect(view.path()).toBe('/staff/patients/61'));
    expect(posts(fetchMock).map(sent)).toEqual([{}]);
  });

  it('sends what is known, with Arabic digits as Western ones', async () => {
    const { fetchMock, view } = await openForm(undefined, 'ar');
    expect(dialog().getByText('اكتب اللي تعرفه، أو متكتبش حاجة. تقدر تضيف الإثبات بعدين.')).toBeInTheDocument();
    await userEvent.type(dialog().getByLabelText('الاسم بالكامل'), 'أحمد سامي');
    await userEvent.type(dialog().getByLabelText('الموبايل'), '٠١٠٠١٢٣٤٥٦٧');
    await userEvent.selectOptions(dialog().getByLabelText('النوع'), 'M');
    await userEvent.type(dialog().getByLabelText('وصف (اختياري)'), 'جاكت أزرق');
    // Read in the direction of what is typed, whatever the page's language.
    expect(dialog().getByLabelText('وصف (اختياري)')).toHaveAttribute('dir', 'auto');
    await userEvent.click(dialog().getByRole('button', { name: 'افتح الملف' }));

    await waitFor(() => expect(view.path()).toBe('/staff/patients/61'));
    expect(posts(fetchMock).map(sent)).toEqual([
      { full_name: 'أحمد سامي', phone: '01001234567', gender: 'M', description: 'جاكت أزرق' },
    ]);
  });

  it.each([
    ['Full name', 'A', 'Enter the full name.'],
    ['Full name', 'Ahmed 01001234567', "Don't write an ID or phone number here."],
    ['Mobile', '0100', 'Enter an Egyptian mobile: 01 and 9 more digits.'],
    ['Description (optional)', 'ID ٢٩٠٠١١٥٠١٠٠٠١٨', "Don't write an ID or phone number here."],
  ])('%s: "%s" is refused in the form', async (label, typed, message) => {
    const { fetchMock } = await openForm();
    await userEvent.type(dialog().getByLabelText(label), typed);
    await userEvent.click(dialog().getByRole('button', { name: 'Open file' }));

    expect(await dialog().findByText(message)).toBeInTheDocument();
    expect(dialog().getByLabelText(label)).toHaveAttribute('aria-invalid', 'true');
    expect(posts(fetchMock)).toHaveLength(0);
  });

  it('a likely match is shown with its file; a new name asks again', async () => {
    const { fetchMock, view } = await openForm((body) =>
      body?.acknowledge_duplicate_warning ? json(201, UNKNOWN) : json(409, { code: 'POSSIBLE_DUPLICATE', candidates: [MONA_SUMMARY] }),
    );
    await userEvent.type(dialog().getByLabelText('Full name'), 'Mona Ali');
    await userEvent.type(dialog().getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Open file' }));

    expect(await dialog().findByRole('link', { name: 'Mona Ali' })).toHaveAttribute('href', '/staff/patients/41');
    await userEvent.click(dialog().getByLabelText('This is a different person'));
    await userEvent.type(dialog().getByLabelText('Full name'), 'a');
    expect(dialog().queryByLabelText('This is a different person')).not.toBeInTheDocument();

    await userEvent.click(dialog().getByRole('button', { name: 'Open file' }));
    await userEvent.click(await dialog().findByLabelText('This is a different person'));
    await userEvent.click(dialog().getByRole('button', { name: 'Open file' }));
    await waitFor(() => expect(view.path()).toBe('/staff/patients/61'));
    expect(posts(fetchMock).map((r) => sent(r).acknowledge_duplicate_warning)).toEqual([undefined, undefined, true]);
  });
});

describe('the files waiting for an ID', () => {
  it('shows who waits, and more on request without repeats', async () => {
    openAs(['RECEPTIONIST'], '/staff/patients', {
      [WAITING_PATH]: () =>
        json(200, { items: [row(61, 30, { gender: 'M', description: 'blue jacket' }), row(60, 29, { full_name: 'Sara Adel' })], total: 3, next_cursor: 'c1' }),
      // A file opened in between pushed one row onto the next page.
      [`${WAITING_PATH}?cursor=c1`]: () => json(200, { items: [row(60, 29, { full_name: 'Sara Adel' }), row(59, 28)], total: 3 }),
    });

    const list = within(await screen.findByRole('region', { name: 'Waiting for ID (3)' }));
    expect(list.getByRole('link', { name: 'Unidentified' })).toHaveAttribute('href', '/staff/patients/61');
    for (const text of ['30', 'Male', 'blue jacket']) expect(list.getByText(text)).toBeInTheDocument();
    expect(list.getAllByText('23 December 2026 at 03:30')).toHaveLength(2);

    await userEvent.click(list.getByRole('button', { name: 'Show more' }));
    await waitFor(() => expect(list.getAllByRole('row')).toHaveLength(4)); // the head and three files
    expect(list.getAllByRole('link', { name: 'Sara Adel' })).toHaveLength(1);
    expect(list.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });

  it('stays under the search results, however many wait', async () => {
    openAs(['NURSE'], '/staff/patients', {
      [WAITING_PATH]: () => json(200, { items: [row(61, 30)], total: 1 }),
      '/api/v1/patients/search?file_no=12': () => json(200, { items: [MONA_SUMMARY], truncated: false }),
    });
    const list = await screen.findByRole('region', { name: 'Waiting for ID (1)' });
    await userEvent.type(screen.getByLabelText('National ID, file number or name'), '12');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    const found = await screen.findByRole('link', { name: 'Mona Ali' });
    expect(found.compareDocumentPosition(list) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('is not there when nobody waits', async () => {
    const { fetchMock } = openAs(['NURSE'], '/staff/patients');
    await screen.findByRole('button', { name: 'New patient' });
    await waitFor(() => expect(requestsTo(fetchMock, WAITING_PATH)).toHaveLength(1));
    expect(screen.queryByText(/Waiting for ID/)).not.toBeInTheDocument();
  });

  it('a list that fails leaves search usable and can be tried again', async () => {
    let tries = 0;
    openAs(['NURSE'], '/staff/patients', {
      [WAITING_PATH]: () => (++tries === 1 ? json(500, {}) : json(200, { items: [row(61, 30)], total: 1 })),
      '/api/v1/patients/search?file_no=12': () => json(200, { items: [MONA_SUMMARY], truncated: false }),
    });
    const retry = await screen.findByRole('button', { name: 'Try again' });
    await userEvent.type(screen.getByLabelText('National ID, file number or name'), '12');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByRole('link', { name: 'Mona Ali' })).toBeInTheDocument();

    await userEvent.click(retry);
    expect(await screen.findByRole('link', { name: 'Unidentified' })).toBeInTheDocument();
  });

  it('a page that fails keeps the rows and offers the same page again', async () => {
    let tries = 0;
    openAs(['NURSE'], '/staff/patients', {
      [WAITING_PATH]: () => json(200, { items: [row(61, 30)], total: 2, next_cursor: 'c1' }),
      [`${WAITING_PATH}?cursor=c1`]: () => (++tries === 1 ? json(500, {}) : json(200, { items: [row(60, 29)], total: 2 })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Show more' }));
    const retry = await screen.findByRole('button', { name: 'Try again' });
    expect(screen.getAllByRole('link', { name: 'Unidentified' })).toHaveLength(1);
    await userEvent.click(retry);
    await waitFor(() => expect(screen.getAllByRole('link', { name: 'Unidentified' })).toHaveLength(2));
  });
});

describe('a file without an ID', () => {
  it.each([
    ['en', 'Unidentified', 'No ID yet', 'This file has no ID yet. Add it when you have it.', 'Portal access opens after the ID is added.', 'Add ID'],
    ['ar', 'مجهول الهوية', 'من غير إثبات', 'الملف ده لسه من غير إثبات. ضيفه لما يبقى معاك.', 'دخول البوابة بيتفتح بعد إضافة الإثبات.', 'ضيف الإثبات'],
  ] as const)('says so, in %s, and keeps the portal closed', async (locale, name, tag, notice, portal, add) => {
    const { fetchMock } = openAs(['ADMIN', 'DOCTOR'], '/staff/patients/61', {}, locale);

    expect(await screen.findByRole('heading', { name })).toBeInTheDocument();
    for (const text of [tag, notice, portal, 'about 40, blue jacket']) expect(screen.getByText(text)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: add })).toBeInTheDocument();
    const panel = within(screen.getByText(portal).closest('section')!);
    expect(panel.queryByRole('button')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/patients/61/portal-access')).toHaveLength(0);
  });

  it('a search result without a name reads "Unidentified" with its tag', async () => {
    openAs(['NURSE'], '/staff/patients', {
      '/api/v1/patients/search?file_no=30': () =>
        json(200, { items: [{ id: 61, file_no: 30, gender: 'M', identifier_type: 'NONE' }], truncated: false }),
    });
    await userEvent.type(await screen.findByLabelText('National ID, file number or name'), '30');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    expect(await screen.findByRole('link', { name: 'Unidentified' })).toHaveAttribute('href', '/staff/patients/61');
    expect(screen.getByText('No ID yet')).toBeInTheDocument();
  });

  it('its details have a sex and a description, and the name may stay empty', async () => {
    const { fetchMock } = openAs(['NURSE'], '/staff/patients/61', {
      '/api/v1/patients/61': (_body, init) => json(200, init.method === 'PATCH' ? { ...UNKNOWN, gender: 'F', description: 'grey coat' } : UNKNOWN),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    await userEvent.selectOptions(dialog().getByLabelText('Sex'), 'F');
    const description = dialog().getByLabelText('Description');
    expect(description).toHaveAttribute('dir', 'auto');
    await userEvent.clear(description);
    await userEvent.type(description, 'call 01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    expect(await dialog().findByText("Don't write an ID or phone number here.")).toBeInTheDocument();

    await userEvent.clear(description);
    await userEvent.type(description, 'grey coat');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('grey coat')).toBeInTheDocument();
    const patches = requestsTo(fetchMock, '/api/v1/patients/61').filter((r) => r.method === 'PATCH');
    expect(patches.map(sent)).toEqual([{ gender: 'F', description: 'grey coat' }]);
  });

  it('an ID added meanwhile is why the edit is refused, and the file is read again', async () => {
    let refused = false;
    openAs(['NURSE'], '/staff/patients/61', {
      '/api/v1/patients/61': (_body, init) => {
        if (init.method !== 'PATCH') return json(200, refused ? { ...MONA, id: 61, file_no: 30 } : UNKNOWN);
        refused = true;
        return json(400, { code: 'IMMUTABLE_FIELD' });
      },
      '/api/v1/patients/61/portal-access': () => json(200, NO_ACCESS),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    await userEvent.selectOptions(dialog().getByLabelText('Sex'), 'F');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));

    expect(await screen.findByRole('heading', { name: 'Mona Ali' })).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(
      "Someone added an ID to this file, so your changes weren't saved. Check the details and edit again.",
    );
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it("the emergency contact's name takes no long number either", async () => {
    const { fetchMock } = openAs(['NURSE'], '/staff/patients/41');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    await userEvent.type(dialog().getByLabelText('Emergency contact'), 'Omar 01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));

    expect(await dialog().findByText("Don't write an ID or phone number here.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/patients/41').every((r) => (r.method ?? 'GET') === 'GET')).toBe(true);
  });

  it('a file with an ID has neither field, and no notice', async () => {
    openAs(['NURSE'], '/staff/patients/41');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    expect(dialog().getByLabelText('Full name')).toBeInTheDocument();
    expect(dialog().queryByLabelText('Sex')).not.toBeInTheDocument();
    expect(dialog().queryByLabelText('Description')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add ID' })).not.toBeInTheDocument();
  });
});

describe('adding the ID', () => {
  async function openForm(handlers: Record<string, Handler>, roles = ['RECEPTIONIST']) {
    const out = openAs(roles, '/staff/patients/61', handlers);
    await userEvent.click(await screen.findByRole('button', { name: 'Add ID' }));
    return out;
  }
  async function fill(nid = NID) {
    await userEvent.type(dialog().getByLabelText('National ID number'), nid);
    await userEvent.type(dialog().getByLabelText('Full name'), 'Ahmed Sami');
    await userEvent.type(dialog().getByLabelText('Mobile'), '01001234567');
  }
  const submit = () => userEvent.click(dialog().getByRole('button', { name: 'Add ID' }));

  it('asks for the missing name and mobile, then shows the same file as a normal one', async () => {
    let added = false;
    const { fetchMock } = await openForm({
      '/api/v1/patients/61': () => json(200, UNKNOWN),
      [IDENTITY]: () => {
        added = true;
        return json(200, { ...MONA, id: 61, file_no: 30, full_name: 'Ahmed Sami', gender: 'M' });
      },
      '/api/v1/patients/61/portal-access': () => json(200, NO_ACCESS),
    });
    await submit();
    for (const text of ['This is not a valid national ID number.', 'Enter the full name.', 'Enter an Egyptian mobile: 01 and 9 more digits.']) {
      expect(dialog().getByText(text)).toBeInTheDocument();
    }
    expect(added).toBe(false);

    await fill();
    await submit();
    expect(await screen.findByRole('heading', { name: 'Ahmed Sami' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.queryByText('This file has no ID yet. Add it when you have it.')).not.toBeInTheDocument();
    expect(screen.getByText(/File no\. 30/)).toBeInTheDocument();
    expect(await screen.findByText('No portal access')).toBeInTheDocument();
    expect(requestsTo(fetchMock, IDENTITY).map(sent)).toEqual([
      { identifier_type: 'NATIONAL_ID', national_id: NID, full_name: 'Ahmed Sami', phone: '01001234567', acknowledge_duplicate_warning: false },
    ]);
    expect(document.body.textContent).not.toMatch(/\d{14}/);
  });

  it('starts from the name and mobile the file has', async () => {
    await openForm({ '/api/v1/patients/61': () => json(200, { ...UNKNOWN, full_name: 'Ahmed Sami', phone: '01112223334' }) });
    expect(dialog().getByLabelText('Full name')).toHaveValue('Ahmed Sami');
    expect(dialog().getByLabelText('Mobile')).toHaveValue('01112223334');
  });

  const OTHER_SEX = /^The ID says/;

  it('says when the ID and the file disagree on the sex, before it is sent', async () => {
    const { fetchMock } = await openForm({ '/api/v1/patients/61': () => json(200, { ...UNKNOWN, gender: 'F' }) });
    expect(dialog().queryByText(OTHER_SEX)).not.toBeInTheDocument();
    await fill();
    expect(dialog().getByRole('alert')).toHaveTextContent(
      "The ID says male, but this file says female. Make sure it's this patient's ID: once added, it can't be removed.",
    );
    expect(requestsTo(fetchMock, IDENTITY)).toHaveLength(0);
    // Staff may have guessed wrong, so it can still be added.
    expect(dialog().getByRole('button', { name: 'Add ID' })).toBeEnabled();

    await userEvent.click(dialog().getByLabelText('Passport'));
    expect(dialog().queryByText(OTHER_SEX)).not.toBeInTheDocument();
  });

  it.each([['M'], [undefined]])('says nothing when the file has the same sex or none (%s)', async (gender) => {
    await openForm({ '/api/v1/patients/61': () => json(200, { ...UNKNOWN, gender }) });
    await fill();
    expect(dialog().getByText(/^Born/)).toBeInTheDocument();
    expect(dialog().queryByText(OTHER_SEX)).not.toBeInTheDocument();
  });

  const UNDER_21 = "This ID is for someone under 21, so it can't be added during the Beta. The file and its visits stay.";

  it('under 21 is said before sending when the number shows it', async () => {
    const { fetchMock } = await openForm({ '/api/v1/patients/61': () => json(200, { ...UNKNOWN, gender: 'F' }) });
    await fill(MINOR_NID);
    expect(dialog().getByText(UNDER_21)).toBeInTheDocument();
    // This ID can't be added at all, so the other warning would only contradict it.
    expect(dialog().queryByText(OTHER_SEX)).not.toBeInTheDocument();
    expect(dialog().getByRole('button', { name: 'Add ID' })).toBeDisabled();
    expect(requestsTo(fetchMock, IDENTITY)).toHaveLength(0);
  });

  it("under 21 is said on the server's answer too", async () => {
    await openForm({ [IDENTITY]: () => json(422, { code: 'MINOR_NOT_SUPPORTED_IN_BETA' }) });
    await fill();
    await submit();
    expect(await dialog().findByText(UNDER_21)).toBeInTheDocument();
  });

  it('an ID someone else added meanwhile is said, and the file read again', async () => {
    let reads = 0;
    await openForm({
      '/api/v1/patients/61': () => json(200, ++reads === 1 ? UNKNOWN : { ...MONA, id: 61, file_no: 30 }),
      '/api/v1/patients/61/portal-access': () => json(200, NO_ACCESS),
      [IDENTITY]: () => json(409, { code: 'PATIENT_HAS_ID' }),
    });
    await fill();
    await submit();
    expect(await screen.findByRole('heading', { name: 'Mona Ali' })).toBeInTheDocument();
    expect(screen.getByText('Someone already added an ID to this file.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('a patient already here: names their file and opens it', async () => {
    const { view } = await openForm({ [IDENTITY]: () => json(409, { code: 'PATIENT_EXISTS', match: MONA_SUMMARY }) });
    await fill();
    await submit();
    expect(await dialog().findByText('This patient is already registered at this clinic (file no. 12).')).toBeInTheDocument();
    await userEvent.click(dialog().getByRole('button', { name: 'Open their file' }));
    expect(await screen.findByRole('heading', { name: 'Mona Ali' })).toBeInTheDocument();
    expect(view.path()).toBe('/staff/patients/41');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('a likely match asks first, and one tick adds it anyway', async () => {
    const { fetchMock } = await openForm({
      [IDENTITY]: (body) =>
        body?.acknowledge_duplicate_warning
          ? json(200, { ...MONA, id: 61, file_no: 30, full_name: 'Ahmed Sami' })
          : json(409, { code: 'POSSIBLE_DUPLICATE', candidates: [{ id: 60, file_no: 29, identifier_type: 'NONE' }] }),
      '/api/v1/patients/61/portal-access': () => json(200, NO_ACCESS),
    });
    await fill();
    await submit();
    expect(await dialog().findByRole('link', { name: 'Unidentified' })).toHaveAttribute('href', '/staff/patients/60');
    await userEvent.click(dialog().getByLabelText('This is a different person'));
    await submit();
    expect(await screen.findByRole('heading', { name: 'Ahmed Sami' })).toBeInTheDocument();
    expect(requestsTo(fetchMock, IDENTITY)).toHaveLength(2);
  });
});
