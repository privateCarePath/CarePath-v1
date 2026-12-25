import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { StaffType } from '../../lib/jwt';
import { json, requestsTo, type Handler } from '../../test-backend';
import type { Locale } from '../../i18n/I18n';
import { openAs } from '../patients/testKit';

// One staff member, for the clinic's administrators: details, a new password link, removal (STP-3 to 6).

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const PERSON = '/api/v1/clinic/staff/people/4';
const LINK = `${PERSON}/password-link`;
const REMOVE = `${PERSON}/remove`;
const URL = 'https://app.test/new-password#token=pw4';

const HANA = {
  person_id: 4,
  full_name: 'Dr Hana Adel',
  email: 'hana@example.com',
  self: false,
  roles: [
    // 22:30 UTC is already the next day in Cairo.
    { staff_type: 'ADMIN', joined_at: '2026-12-05T10:00:00Z' },
    { staff_type: 'DOCTOR', specialty: 'Neurology', joined_at: '2026-12-02T22:30:00Z' },
  ],
  visits_recorded: 34,
  last_visit_at: '2026-12-22T22:30:00Z',
};
const made = () => json(201, { invite_url: URL, expires_at: '2026-12-25T10:00:00Z' });

const LIST: Record<string, Handler> = {
  '/api/v1/clinic/staff': () => json(200, []),
  '/api/v1/clinic/staff/pending': () => json(200, []),
  '/api/v1/clinic/staff/former': () => json(200, []),
};

function open(handlers: Record<string, Handler> = {}, locale: Locale = 'en', path = '/staff/team/4', roles: StaffType[] = ['ADMIN']) {
  return openAs(roles, path, { [PERSON]: () => json(200, HANA), ...LIST, ...handlers }, locale);
}
const row = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling!;
const button = (name: string) => screen.findByRole('button', { name });

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the page of one staff member', () => {
  it('shows who they are, since when, and how many visits they recorded', async () => {
    open();

    expect(await screen.findByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
    expect(screen.getByText('Admin · Doctor')).toBeInTheDocument();
    expect(row('Email').querySelector('bdi[dir="ltr"]')).toHaveTextContent('hana@example.com');
    expect(row('Specialty')).toHaveTextContent('Neurology');
    expect(row('Joined')).toHaveTextContent('3 December 2026');
    expect(row('Visits recorded')).toHaveTextContent('34, the last on 23 December 2026');
    expect(within(screen.getByRole('main')).getByRole('link', { name: 'Staff' })).toHaveAttribute('href', '/staff/team');
  });

  it('reads right in Arabic', async () => {
    open({}, 'ar');

    expect(await screen.findByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
    expect(screen.getByText('مسؤول · طبيب')).toBeInTheDocument();
    expect(row('زيارات سجّلها')).toHaveTextContent('34، آخرها 23 ديسمبر 2026');
    expect(row('انضمّ في')).toHaveTextContent('3 ديسمبر 2026');
    expect(screen.getByRole('button', { name: 'رابط كلمة مرور جديدة' })).toBeInTheDocument();
  });

  it.each([
    ['VERIFIED', 'Verified', 'موثّق'],
    ['PENDING', 'Waiting for CarePath', 'مستني CarePath'],
    ['REJECTED', 'Rejected', 'مرفوض'],
    ['WITHDRAWN', 'Withdrawn', 'مسحوب'],
    ['NOT_SENT', 'Not sent', 'لسه مابعتش'],
  ])('says where a doctor\'s licence stands: %s', async (state, en, ar) => {
    const handlers = { [PERSON]: () => json(200, { ...HANA, licence_status: state }) };
    const first = open(handlers);
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(row('Licence')).toHaveTextContent(en);
    first.view.unmount();
    open(handlers, 'ar');
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(row('الترخيص')).toHaveTextContent(ar);
  });

  it('has no licence line for a nurse', async () => {
    open({ [PERSON]: () => json(200, { ...HANA, roles: [{ staff_type: 'NURSE', joined_at: '2026-12-05T10:00:00Z' }] }) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(screen.queryByText('Licence', { selector: 'dt' })).not.toBeInTheDocument();
  });

  it('says a doctor has no visits yet, and leaves the line out for a receptionist without any', async () => {
    const without = { visits_recorded: 0, last_visit_at: undefined };
    const doctor = open({ [PERSON]: () => json(200, { ...HANA, ...without }) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(row('Visits recorded')).toHaveTextContent('None yet');
    doctor.view.unmount();
    vi.restoreAllMocks();

    open({ [PERSON]: () => json(200, { ...HANA, ...without, roles: [{ staff_type: 'RECEPTIONIST', joined_at: '2026-12-05T10:00:00Z' }] }) });
    await screen.findByText('Receptionist');
    expect(screen.queryByText('Visits recorded')).not.toBeInTheDocument();
    expect(screen.queryByText('Specialty')).not.toBeInTheDocument();
  });

  it('keeps the visits of someone who is no doctor now', async () => {
    open({ [PERSON]: () => json(200, { ...HANA, roles: [{ staff_type: 'ADMIN', joined_at: '2026-12-05T10:00:00Z' }] }) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(row('Visits recorded')).toHaveTextContent('34');
  });

  it('goes back to the list when the person is not on the staff any more', async () => {
    const { view } = open({ [PERSON]: () => json(404, { code: 'STAFF_ROLE_NOT_FOUND' }) });

    expect(await screen.findByText('The list changed. This is how it stands now.')).toBeInTheDocument();
    expect(view.path()).toBe('/staff/team');
  });

  it('offers to try again after an error', async () => {
    let reads = 0;
    open({ [PERSON]: () => (++reads === 1 ? json(500, { code: 'INTERNAL' }) : json(200, HANA)) });

    await userEvent.click(await button('Try again'));
    expect(await screen.findByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
  });

  it.each(['/staff/team/abc', '/staff/team/0', '/staff/team/1e3', '/staff/team/99999999999999999999'])(
    'asks nothing for %s and shows the list',
    async (path) => {
      const { view, fetchMock } = open({}, 'en', path);

      await waitFor(() => expect(view.path()).toBe('/staff/team'));
      expect(await screen.findByText('No active staff yet.')).toBeInTheDocument();
      expect(fetchMock.mock.calls.some(([url]) => String(url).includes('/people/'))).toBe(false);
      expect(screen.queryByText(/The list changed/)).not.toBeInTheDocument();
    },
  );

  it('is not there while the clinic waits for review', async () => {
    const { view, fetchMock } = open({
      '/api/v1/clinic/status': () => json(200, { verification_status: 'PENDING', created_at: '2026-11-01T09:00:00Z' }),
    });

    await waitFor(() => expect(view.path()).toBe('/staff/team'));
    expect(requestsTo(fetchMock, PERSON)).toHaveLength(0);
  });

  it('sends a doctor to their own page', async () => {
    const { view, fetchMock } = open({}, 'en', '/staff/team/4', ['DOCTOR']);
    await waitFor(() => expect(view.path()).toBe('/staff/patients'));
    expect(requestsTo(fetchMock, PERSON)).toHaveLength(0);
  });

  it('marks Staff as the current page in the bar', async () => {
    open();
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    const staff = within(screen.getByRole('navigation')).getByRole('link', { name: 'Staff' });
    expect(staff).toHaveAttribute('href', '/staff/team');
    expect(staff).toHaveAttribute('aria-current', 'page');
  });
});

describe('a new password link', () => {
  const ask = async () => {
    await userEvent.click(await button('New password link'));
    return screen.findByRole('dialog', { name: 'A new password link for Dr Hana Adel?' });
  };

  it('asks first, and Cancel makes nothing', async () => {
    const { fetchMock } = open({ [LINK]: made });

    const dialog = await ask();
    expect(dialog).toHaveTextContent(
      'Give the link only to them. Their password works until the link is used. Then they are signed out on every device. Their account shows that you made the link.',
    );
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, LINK)).toHaveLength(0);
  });

  it('shows the link once, with the words of a password link, and forgets it when closed', async () => {
    const { fetchMock } = open({ [LINK]: made });

    fireEvent.click(within(await ask()).getByRole('button', { name: 'Create link' }));

    expect(await screen.findByDisplayValue(URL)).toBeInTheDocument();
    const dialog = screen.getByRole('dialog', { name: 'The link is ready' });
    expect(dialog).not.toHaveTextContent(/invite/i);
    const href = within(dialog).getByRole('link', { name: /WhatsApp/ }).getAttribute('href')!;
    expect(decodeURIComponent(href.split('text=')[1])).toBe(
      `Hello, this is the link to choose a new password for Nile Family Clinic on CarePath. It works once and until 25 December 2026:\n${URL}`,
    );
    expect(dialog.contains(document.activeElement)).toBe(true);

    fireEvent.click(within(dialog).getByRole('button', { name: 'Done' }));
    expect(screen.queryByDisplayValue(URL)).not.toBeInTheDocument();
    expect(await ask()).toHaveTextContent('Create link');
    expect(requestsTo(fetchMock, LINK)).toHaveLength(1);
  });

  it('writes the message in Arabic', async () => {
    open({ [LINK]: made }, 'ar');
    await userEvent.click(await button('رابط كلمة مرور جديدة'));
    fireEvent.click(await button('أنشئ الرابط'));

    const dialog = await screen.findByRole('dialog', { name: 'الرابط جاهز' });
    expect(dialog).not.toHaveTextContent('دعوة');
    const href = within(dialog).getByRole('link', { name: /واتساب/ }).getAttribute('href')!;
    expect(decodeURIComponent(href)).toContain('ده رابط كلمة المرور الجديدة لحسابك في Nile Family Clinic على CarePath');
  });

  it('two quick taps make one link', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = open({ [LINK]: () => new Promise<Response>((r) => (answer = r)) });

    const create = within(await ask()).getByRole('button', { name: 'Create link' });
    fireEvent.click(create);
    fireEvent.click(create);
    expect(requestsTo(fetchMock, LINK)).toHaveLength(1);
    answer(made());
    expect(await screen.findByDisplayValue(URL)).toBeInTheDocument();
  });

  it('keeps the question open after a failure', async () => {
    let tries = 0;
    open({ [LINK]: () => (++tries === 1 ? json(500, { code: 'INTERNAL' }) : made()) });

    const dialog = await ask();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Create link' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Something went wrong.');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Create link' }));
    expect(await screen.findByDisplayValue(URL)).toBeInTheDocument();
  });

  it('says so when the person was removed meanwhile, and goes back to the list after it', async () => {
    let gone = false;
    const { view } = open({
      [PERSON]: () => (gone ? json(404, { code: 'STAFF_ROLE_NOT_FOUND' }) : json(200, HANA)),
      [LINK]: () => {
        gone = true;
        return json(404, { code: 'STAFF_ROLE_NOT_FOUND' });
      },
    });

    const dialog = await ask();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Create link' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The list changed.');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(view.path()).toBe('/staff/team'));
  });

  it('on your own page leads to My account instead', async () => {
    open({ [PERSON]: () => json(200, { ...HANA, self: true }) });

    expect(await screen.findByRole('link', { name: 'Change your password in My account' })).toHaveAttribute('href', '/staff/account');
    expect(screen.queryByRole('button', { name: 'New password link' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Remove' })).not.toBeInTheDocument();
  });
});

describe('removing from the page', () => {
  const remove = async () => {
    await userEvent.click(await button('Remove'));
    const d = within(await screen.findByRole('dialog', { name: 'Remove Dr Hana Adel?' }));
    fireEvent.click(d.getByLabelText('Left the clinic'));
    fireEvent.click(d.getByRole('button', { name: 'Remove' }));
    return d;
  };

  it('removes the person and goes back to the list', async () => {
    let reason: unknown;
    const { view } = open({
      [REMOVE]: (body) => {
        reason = body?.reason;
        return new Response(null, { status: 204 });
      },
    });
    await remove();
    await waitFor(() => expect(view.path()).toBe('/staff/team'));
    expect(reason).toBe('Left the clinic');
    expect(screen.queryByText(/The list changed/)).not.toBeInTheDocument();
  });

  it('keeps the page when it is the last administrator', async () => {
    const { view } = open({ [REMOVE]: () => json(409, { code: 'LAST_ADMIN' }) });
    const d = await remove();
    expect(await d.findByText('The clinic must keep at least one admin.')).toBeInTheDocument();
    fireEvent.click(d.getByRole('button', { name: 'Back' }));
    expect(view.path()).toBe('/staff/team/4');
    expect(screen.getByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
  });
});
