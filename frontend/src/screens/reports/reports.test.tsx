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
    id: visitId,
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

describe('a report whose link was undone', () => {
  const undone = report(12, { id: 1, link_undone: true, detail: 'Never been there' });

  it('says whose it is and takes no action, beside the report of the right patient', async () => {
    open('/staff/reports?show=all', { [ALL]: () => page([report(12, { id: 2 }), undone]) });

    const [right, wrong] = await reports();
    expect(within(right).getByText('Waiting for an answer')).toBeInTheDocument();
    expect(within(right).getAllByRole('button')).toHaveLength(2);
    expect(within(wrong).getByText('From another patient, before the link was undone')).toBeInTheDocument();
    expect(within(wrong).getByText('Never been there')).toBeInTheDocument();
    expect(within(wrong).queryByText('Waiting for an answer')).not.toBeInTheDocument();
    expect(within(wrong).queryAllByRole('button')).toHaveLength(0);
    expect(right.id).not.toBe(wrong.id);
  });

  it('says so in Arabic', async () => {
    open('/staff/reports?show=all', { [ALL]: () => page([undone]) }, { locale: 'ar' });
    expect(await screen.findByText('من مريض تاني، قبل ما الربط يتلغي')).toBeInTheDocument();
  });
});

describe('the menu', () => {
  it('shows how many reports wait for an answer', async () => {
    open('/staff');

    expect(await screen.findByRole('link', { name: 'Reports, 3 unanswered' })).toHaveAttribute('href', '/staff/reports');
    expect(menu().getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual([
      '/staff/reports',
      '/staff/access',
      '/staff/team',
    ]);
  });

  it('puts Reports between Patients and Staff for a doctor who is an administrator too', async () => {
    open('/staff/reports', {}, { roles: ['ADMIN', 'DOCTOR'] });

    expect(await screen.findByRole('link', { name: 'Reports, 3 unanswered' })).toHaveAttribute('aria-current', 'page');
    expect(menu().getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual([
      '/staff/today',
      '/staff/patients',
      '/staff/reports',
      '/staff/access',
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

    await waitFor(() => expect(view.path()).toBe('/staff/today'));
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

  it('Reports in the menu reads the list again, not only the number', async () => {
    let waiting = 1;
    const { fetchMock } = open('/staff/reports', {
      [UNANSWERED]: () => page([report(21), report(20)].slice(0, waiting)),
      [COUNT]: () => json(200, { unanswered: waiting }),
    });
    expect(await reports()).toHaveLength(1);
    waiting = 2;

    await userEvent.click(await screen.findByRole('link', { name: 'Reports, 1 unanswered' }));

    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(2));
    expect(requestsTo(fetchMock, UNANSWERED)).toHaveLength(2);
    await userEvent.click(screen.getByRole('tab', { name: 'All' }));
    expect(await screen.findByText('No patient has reported a visit.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, ALL)).toHaveLength(1);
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

const minute = (iso: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(iso));
const VISIT_DAY = '2026-12-18T10:00:00+02:00';
const REPLY = '/api/v1/visits/21/dispute/responses';
const WITHDRAW = '/api/v1/visits/21/dispute/withdraw';

describe('answering from the Reports page', () => {
  it('names each button with its report', async () => {
    open('/staff/reports', { [UNANSWERED]: () => page([report(21), report(20, { file_no: 40, withdrawn_at: '2026-12-21T09:00:00Z' })]) });

    await reports();
    expect(screen.getAllByRole('button', { name: /^(Reply|Withdraw)/ }).map((b) => b.getAttribute('aria-labelledby'))).toHaveLength(3);
    expect(screen.getByRole('button', { name: `Reply File 12 ${minute(VISIT_DAY)}` })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: `Withdraw the visit File 12 ${minute(VISIT_DAY)}` })).toBeInTheDocument();
    // A withdrawn visit can still be replied to, not withdrawn again.
    expect(screen.getByRole('button', { name: `Reply File 40 ${minute(VISIT_DAY)}` })).toBeInTheDocument();
  });

  it('sends a reply, reads the list and the number again, and says it was sent', async () => {
    let open21 = true;
    const { fetchMock } = open('/staff/reports', {
      [UNANSWERED]: () => page(open21 ? [report(21, { detail: 'I was away' }), report(20)] : [report(20)]),
      [COUNT]: () => json(200, { unanswered: open21 ? 2 : 1 }),
      [REPLY]: () => {
        open21 = false;
        return json(201, { id: 1, kind: 'REPLY', body: 'We are checking', author_name: 'Nadia Admin', created_at: '2026-12-21T09:00:00Z' });
      },
    });
    await reports();
    await userEvent.click(screen.getAllByRole('button', { name: /^Reply/ })[0]);
    const dialog = within(screen.getByRole('dialog', { name: 'Reply to the report' }));
    expect(dialog.getByLabelText('Your reply')).toHaveAccessibleDescription(
      `File 12 ${minute(VISIT_DAY)} Wasn't at the clinic that day I was away The patient reads this in the portal, and you can't change it later.`,
    );
    await userEvent.type(dialog.getByLabelText('Your reply'), 'We are checking');
    await userEvent.click(dialog.getByRole('button', { name: 'Send the reply' }));

    const done = await screen.findByText('Reply sent.');
    expect(done.closest('[role="status"]')).toHaveFocus();
    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(1));
    expect(await screen.findByRole('link', { name: 'Reports, 1 unanswered' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(JSON.parse(requestsTo(fetchMock, REPLY)[0].body as string)).toEqual({ body: 'We are checking' });
    expect(done.closest('[role="status"]')).toHaveFocus();
  });

  it('withdrawing asks first, says it is final, needs a reason, and is sent once', async () => {
    let release = () => {};
    let gone = false;
    const { fetchMock } = open('/staff/reports?show=all', {
      [ALL]: () => page([report(21, gone ? { answered: true, withdrawn_at: '2026-12-21T09:00:00Z' } : { corrected_at: '2026-12-19T09:00:00Z' })]),
      [COUNT]: () => json(200, { unanswered: gone ? 0 : 1 }),
      [WITHDRAW]: () =>
        new Promise<Response>((resolve) => {
          release = () => {
            gone = true;
            resolve(new Response(null, { status: 204 }));
          };
        }),
    });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: /^Withdraw/ }));

    const dialog = within(screen.getByRole('dialog', { name: 'Withdraw this visit?' }));
    const field = dialog.getByLabelText('Reason');
    expect(field).toHaveFocus();
    expect(field).toHaveAttribute('maxlength', '1000');
    expect(field).toHaveAccessibleDescription(
      `File 12 ${minute(VISIT_DAY)} Correction ${minute('2026-12-19T09:00:00Z')} Wasn't at the clinic that day The visit and all its corrections leave the patient's file. You can't undo this. The patient reads this in the portal. Don't write the diagnosis here.`,
    );
    // Next to the field, so a long report can't push it off a phone's screen.
    expect(field.closest('.field')!.previousElementSibling).toHaveTextContent("You can't undo this.");
    const confirm = dialog.getByRole('button', { name: 'Withdraw' });
    expect(confirm).toBeDisabled();
    await userEvent.type(field, '  {Enter}');
    expect(confirm).toBeDisabled();
    await userEvent.type(field, 'Wrong patient ');
    await userEvent.dblClick(confirm);

    expect(dialog.getByRole('button', { name: 'Cancel' })).toBeDisabled();
    await userEvent.keyboard('{Escape}');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(requestsTo(fetchMock, WITHDRAW)).toHaveLength(1);
    expect(JSON.parse(requestsTo(fetchMock, WITHDRAW)[0].body as string)).toEqual({ reason: 'Wrong patient' });

    await act(async () => release());
    expect((await screen.findByText('The visit was withdrawn.')).closest('[role="status"]')).toHaveFocus();
    expect(await screen.findByText('Withdrawn')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Reply/ })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Withdraw/ })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Reports' })).toBeInTheDocument();
  });

  it('Cancel withdraws nothing', async () => {
    const { fetchMock } = open('/staff/reports', { [UNANSWERED]: () => page([report(21)]) });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: /^Withdraw/ }));
    await userEvent.type(screen.getByLabelText('Reason'), 'Wrong patient');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Withdraw/ })).toHaveFocus();
    expect(requestsTo(fetchMock, WITHDRAW)).toHaveLength(0);
  });

  it('a visit a colleague already withdrew closes the dialog, says so, and shows the list as it is now', async () => {
    let lists = 0;
    open('/staff/reports', {
      [UNANSWERED]: () => page(++lists === 1 ? [report(21), report(20)] : [report(20)]),
      [WITHDRAW]: () => json(409, { status: 409, code: 'VISIT_ALREADY_VOIDED' }),
    });
    await reports();
    await userEvent.click(screen.getAllByRole('button', { name: /^Withdraw/ })[0]);
    await userEvent.type(screen.getByLabelText('Reason'), 'Wrong patient');
    await userEvent.click(screen.getByRole('button', { name: 'Withdraw' }));

    expect((await screen.findByText('This visit was already withdrawn.')).closest('[role="status"]')).toHaveFocus();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(1));
  });

  it.each([
    ['OWN_REPORT', 409, 'You made this report as a patient, so a colleague has to handle it.'],
    ['INTERNAL_ERROR', 500, 'Something went wrong. Try again in a moment.'],
  ])('a withdrawal refused with %s keeps the dialog and the reason', async (code, status, line) => {
    open('/staff/reports', { [UNANSWERED]: () => page([report(21)]), [WITHDRAW]: () => json(status, { status, code }) });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: /^Withdraw/ }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Reason'), 'Wrong patient');
    await userEvent.click(dialog.getByRole('button', { name: 'Withdraw' }));

    expect(await dialog.findByRole('alert')).toHaveTextContent(line);
    expect(dialog.getByLabelText('Reason')).toHaveValue('Wrong patient');
    expect(dialog.getByRole('button', { name: 'Withdraw' })).toBeEnabled();
  });

  it('a page still loading when the list is read again adds nothing to it', async () => {
    let release = (_: Response) => {};
    let lists = 0;
    open('/staff/reports', {
      [UNANSWERED]: () => (++lists === 1 ? page([report(21), report(20)], 'c1') : page([report(20)], 'c1')),
      [`${UNANSWERED}&cursor=c1`]: () => new Promise<Response>((resolve) => (release = resolve)),
      [WITHDRAW]: () => new Response(null, { status: 204 }),
    });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: 'Show more' }));
    await userEvent.click(screen.getAllByRole('button', { name: /^Withdraw/ })[0]);
    await userEvent.type(screen.getByLabelText('Reason'), 'Wrong patient');
    await userEvent.click(screen.getByRole('button', { name: 'Withdraw' }));
    await waitFor(() => expect(screen.getAllByRole('article')).toHaveLength(1));

    await act(async () => release(page([report(19)])));

    expect(screen.getAllByRole('article')).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Show more' })).toBeInTheDocument();
  });

  it('a page that arrives while a dialog is open leaves the focus, and the typing, in the dialog', async () => {
    let release = (_: Response) => {};
    open('/staff/reports', {
      [UNANSWERED]: () => page([report(21)], 'c1'),
      [`${UNANSWERED}&cursor=c1`]: () => new Promise<Response>((resolve) => (release = resolve)),
    });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: 'Show more' }));
    await userEvent.click(screen.getByRole('button', { name: /^Withdraw/ }));
    await userEvent.type(screen.getByLabelText('Reason'), 'Wrong ');

    await act(async () => release(page([report(19)])));
    expect(screen.getAllByRole('article')).toHaveLength(2);
    await userEvent.keyboard('patient');

    expect(screen.getByLabelText('Reason')).toHaveValue('Wrong patient');
    // Nor later, once the dialog is closed.
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.getAllByRole('button', { name: /^Withdraw/ })[0]).toHaveFocus();
  });

  it('withdraws in Arabic', async () => {
    open('/staff/reports', { [UNANSWERED]: () => page([report(21)]) }, { locale: 'ar' });
    await reports();
    await userEvent.click(screen.getByRole('button', { name: /^اسحب الزيارة/ }));

    const dialog = within(screen.getByRole('dialog', { name: 'تسحب الزيارة دي؟' }));
    expect(dialog.getByText('الزيارة وكل تصحيحاتها هتخرج من ملف المريض. ومش هتقدر ترجع فيها.')).toBeInTheDocument();
    expect(dialog.getByLabelText('السبب')).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'اسحب' })).toBeDisabled();
  });
});
