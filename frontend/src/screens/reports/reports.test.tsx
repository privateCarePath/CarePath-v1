import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza' };
const COUNT = '/api/v1/clinic/disputes/count';
const UNANSWERED = '/api/v1/clinic/disputes?unanswered=true';
const ALL = '/api/v1/clinic/disputes?unanswered=false';

function b64url(text: string) {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function jwt(staffTypes: string[]) {
  return `${b64url('{"alg":"HS256"}')}.${b64url(JSON.stringify({ sub: '7', facility_id: 3, staff_types: staffTypes }))}.sig`;
}

/** A report as the server sends it: absent fields are left out. */
function report(visitId: number, extra: Record<string, unknown> = {}) {
  return {
    visit_id: visitId,
    file_no: 12,
    visit_datetime: '2026-12-18T10:00:00+02:00',
    doctor_name: 'Dr. Sami Fouad',
    reason: 'I_DID_NOT_ATTEND',
    reported_at: '2026-12-20T09:00:00Z',
    answered: false,
    answers: [],
    ...extra,
  };
}

const page = (items: unknown[], next_cursor?: string) => json(200, { items, ...(next_cursor && { next_cursor }) });

function open(path: string, handlers: Record<string, Handler> = {}, options: { roles?: string[]; locale?: Locale; status?: string } = {}) {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(options.roles ?? ['ADMIN']), expires_in: 900 }),
    '/api/v1/clinic/status': () =>
      json(200, { verification_status: options.status ?? 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/users/7': () => json(200, { id: 7, facility_id: 3, full_name: 'Nadia Admin', email: 'n@nile.test', active: true }),
    '/api/v1/clinic/staff': () => json(200, []),
    '/api/v1/clinic/staff/pending': () => json(200, []),
    [COUNT]: () => json(200, { unanswered: 3 }),
    [UNANSWERED]: () => page([]),
    [ALL]: () => page([]),
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { live: true, locale: options.locale ?? 'en' }) };
}

const menu = () => within(screen.getByRole('navigation'));
const reports = () => screen.findAllByRole('article');

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the menu', () => {
  it('shows how many reports wait for an answer', async () => {
    open('/staff');

    expect(await screen.findByRole('link', { name: 'Reports, 3 unanswered' })).toHaveAttribute('href', '/staff/reports');
    expect(menu().getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual(['/staff/reports', '/staff']);
  });

  it('puts Reports between Patients and Staff for a doctor who is an administrator too', async () => {
    open('/staff/reports', {}, { roles: ['ADMIN', 'DOCTOR'] });

    expect(await screen.findByRole('link', { name: 'Reports, 3 unanswered' })).toHaveAttribute('aria-current', 'page');
    expect(menu().getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual([
      '/staff/patients',
      '/staff/reports',
      '/staff/team',
    ]);
  });

  it('shows no number when none wait, or when it could not be read', async () => {
    const { view, fetchMock } = open('/staff', { [COUNT]: () => json(200, { unanswered: 0 }) });
    await waitFor(() => expect(requestsTo(fetchMock, COUNT)).toHaveLength(1));
    expect(await screen.findByRole('link', { name: 'Reports' })).toBeInTheDocument();
    view.unmount();
    vi.restoreAllMocks();

    const failing = open('/staff', { [COUNT]: () => json(500, { code: 'INTERNAL' }) });
    await waitFor(() => expect(requestsTo(failing.fetchMock, COUNT)).toHaveLength(1));
    expect(await screen.findByRole('link', { name: 'Reports' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('reads the number again on each page change, and keeps the last one if that fails', async () => {
    let reads = 0;
    const { fetchMock } = open('/staff', {
      [COUNT]: () => (++reads === 1 ? json(200, { unanswered: 3 }) : json(500, { code: 'INTERNAL' })),
    });

    await userEvent.click(await screen.findByRole('link', { name: 'Reports, 3 unanswered' }));

    await waitFor(() => expect(requestsTo(fetchMock, COUNT)).toHaveLength(2));
    expect(screen.getByRole('link', { name: 'Reports, 3 unanswered' })).toBeInTheDocument();
  });

  it('leaves Reports out for a doctor, and asks nothing', async () => {
    const { fetchMock, view } = open('/staff/reports', {}, { roles: ['DOCTOR'] });

    await waitFor(() => expect(view.path()).toBe('/staff/patients'));
    expect(screen.queryByRole('link', { name: /Reports/ })).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, COUNT)).toHaveLength(0);
    expect(requestsTo(fetchMock, UNANSWERED)).toHaveLength(0);
  });

  it('leaves Reports out while the clinic waits for review, and asks nothing', async () => {
    const { fetchMock } = open('/staff', {}, { status: 'PENDING' });

    expect(await screen.findByRole('link', { name: 'Staff' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Reports/ })).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, COUNT)).toHaveLength(0);
  });
});

describe('the Reports page', () => {
  it('shows each report without clinical text', async () => {
    open('/staff/reports?show=all', {
      [ALL]: () =>
        page([
          report(21, { reason: 'OTHER', detail: 'That was my sister' }),
          report(13, {
            file_no: 40,
            corrected_at: '2026-12-19T09:00:00Z',
            answered: true,
            withdrawn_at: '2026-12-21T09:00:00Z',
            answers: [
              { id: 4, kind: 'CORRECTION', body: 'X-ray came back', author_name: 'Dr. Sami Fouad', created_at: '2026-12-20T10:00:00Z' },
              { id: 5, kind: 'WITHDRAWAL', body: 'Wrong patient', author_name: 'Nadia Admin', created_at: '2026-12-21T09:00:00Z' },
            ],
          }),
        ]),
    });

    const [first, second] = await reports();
    expect(screen.getByRole('heading', { level: 1, name: 'Reports' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'All' })).toHaveAttribute('aria-selected', 'true');

    expect(first).toHaveAccessibleName(/^File 12 18 Dec 2026/);
    expect(within(first).getByText('Dr. Sami Fouad')).toBeInTheDocument();
    expect(within(first).getByText('Waiting for an answer')).toBeInTheDocument();
    expect(within(first).getByText('Something else')).toBeInTheDocument();
    expect(within(first).getByText('That was my sister').tagName).toBe('BDI');
    expect(within(first).getByText(/^Reported 20 Dec 2026/)).toBeInTheDocument();
    expect(within(first).queryByText('Withdrawn')).not.toBeInTheDocument();
    expect(within(first).queryByText('Correction')).not.toBeInTheDocument();

    expect(within(second).getByText('Withdrawn')).toBeInTheDocument();
    expect(within(second).queryByText('Waiting for an answer')).not.toBeInTheDocument();
    expect(within(second).getByText(/^19 Dec 2026/)).toBeInTheDocument();
    expect(within(second).getByText('Wrong patient').tagName).toBe('BDI');
    expect(within(second).getByText('Nadia Admin').tagName).toBe('BDI');
    // The corrected version, and the answer a correction gave: a small one may have closed the report.
    expect(within(second).getAllByText('Correction')).toHaveLength(2);
  });

  it('shows a report in Arabic', async () => {
    open('/staff/reports', { [UNANSWERED]: () => page([report(21, { detail: 'I was away' })]) }, { locale: 'ar' });

    const [first] = await reports();
    expect(screen.getByRole('heading', { level: 1, name: 'البلاغات' })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'البلاغات، 3 مستنية رد' })).toBeInTheDocument();
    expect(first).toHaveAccessibleName(/^ملف 12/);
    expect(within(first).getByText('مستنية رد')).toBeInTheDocument();
    expect(within(first).getByText('مكانش في العيادة اليوم ده')).toBeInTheDocument();
    expect(within(first).getByText('I was away').tagName).toBe('BDI');
  });

  it('Show more adds the next page, moves focus to it, and goes away on the last', async () => {
    open('/staff/reports', {
      [UNANSWERED]: () => page([report(21), report(20)], 'c1'),
      [`${UNANSWERED}&cursor=c1`]: () => page([report(19, { file_no: 77 })]),
    });
    expect(await reports()).toHaveLength(2);

    await userEvent.click(screen.getByRole('button', { name: 'Show more' }));

    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(3));
    expect(screen.getAllByRole('article')[2]).toHaveFocus();
    expect(screen.getAllByRole('article')[2]).toHaveAccessibleName(/^File 77/);
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });

  it('keeps the list when the next page fails, and tries it again', async () => {
    let tries = 0;
    open('/staff/reports', {
      [UNANSWERED]: () => page([report(21)], 'c1'),
      [`${UNANSWERED}&cursor=c1`]: () => (++tries === 1 ? json(500, { code: 'INTERNAL' }) : page([report(19)])),
    });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: 'Show more' }));

    const alert = await screen.findByRole('alert');
    expect(screen.getAllByRole('article')).toHaveLength(1);
    await userEvent.click(within(alert).getByRole('button'));

    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(2));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it("a late answer of the other tab never fills this one", async () => {
    let release = (_: Response) => {};
    const { view } = open('/staff/reports', {
      [UNANSWERED]: () => new Promise<Response>((resolve) => (release = resolve)),
      [ALL]: () => page([report(30, { file_no: 30, answered: true })]),
    });

    await userEvent.click(await screen.findByRole('tab', { name: 'All' }));
    expect(await reports()).toHaveLength(1);
    await act(async () => release(page([report(21, { file_no: 21 }), report(20, { file_no: 20 })])));

    expect(screen.getAllByRole('article')).toHaveLength(1);
    expect(screen.getByRole('article')).toHaveAccessibleName(/^File 30/);
    expect(view.path()).toBe('/staff/reports');
  });

  it('offers to try again when the list fails', async () => {
    let tries = 0;
    open('/staff/reports', {
      [UNANSWERED]: () => (++tries === 1 ? json(500, { code: 'INTERNAL' }) : page([report(21)])),
    });

    await userEvent.click(within(await screen.findByRole('alert')).getByRole('button'));

    expect(await reports()).toHaveLength(1);
  });

  it('says when no report waits, and when there are none at all', async () => {
    open('/staff/reports');

    expect(await screen.findByText('No report is waiting for an answer.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('tab', { name: 'All' }));
    expect(await screen.findByText('No patient has reported a visit.')).toBeInTheDocument();
  });
});
