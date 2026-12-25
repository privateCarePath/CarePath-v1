import { readFileSync } from 'node:fs';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { json, requestsTo, type Handler } from '../../test-backend';
import { openAs } from '../patients/testKit';

// Everyone's own page: their details as the clinic has them, and their password (STP-1, 6 to 8).

const PROFILE = '/api/v1/me/profile';
const CHANGE = '/api/v1/auth/change-password';
const OLD = 'old-Passw0rd';
const NEW = 'new-Passw0rd';

const HANA = {
  full_name: 'Dr Hana Adel',
  email: 'hana@example.com',
  clinic_name: 'Nile Clinic',
  roles: [
    { staff_type: 'ADMIN', joined_at: '2026-12-03T10:00:00Z' },
    { staff_type: 'DOCTOR', specialty: 'Neurology', joined_at: '2026-12-02T22:30:00Z' },
  ],
  password_changed_at: '2026-12-23T22:30:00Z',
  password_link_by: 'Mona Adel',
};

function open(roles: string[] = ['DOCTOR'], handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  return openAs(roles, '/staff/account', { [PROFILE]: () => json(200, HANA), ...handlers }, locale);
}
const token = (n: string) => {
  const part = (v: unknown) => btoa(JSON.stringify(v)).replace(/=+$/, '');
  return `${part({ n })}.${part({ sub: '7', facility_id: 3, staff_types: ['DOCTOR'] })}.sig`;
};
const changed = () => json(200, { access_token: token('new'), expires_in: 900 });
const row = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling!;
const current = () => screen.getByLabelText('Current password');
const next = () => screen.getByLabelText('New password');
const again = () => screen.getByLabelText('New password again');
const submit = () => screen.getByRole('button', { name: 'Change password' });

async function fill(now = OLD, first = NEW, second = first) {
  await screen.findByLabelText('Current password');
  fireEvent.change(current(), { target: { value: now } });
  fireEvent.change(next(), { target: { value: first } });
  fireEvent.change(again(), { target: { value: second } });
}

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the page', () => {
  it.each([['ADMIN'], ['DOCTOR'], ['NURSE'], ['RECEPTIONIST']])('opens from the name in the bar for %s', async (role) => {
    const { view } = openAs([role], role === 'ADMIN' ? '/staff/reports' : '/staff/patients', {
      [PROFILE]: () => json(200, HANA),
      '/api/v1/clinic/disputes?show=unanswered&page=0': () => json(200, { items: [], total: 0 }),
    });

    const link = await within(await screen.findByRole('banner')).findByRole('link', { name: /Dr\. Omar Sami/ });
    expect(link).toHaveAccessibleName(/My account/);
    // On a phone the name is hidden, and these words show in its place.
    expect(within(link).getByText('My account')).toHaveClass('app-person-own');
    await userEvent.click(link);

    expect(view.path()).toBe('/staff/account');
    expect(await screen.findByRole('heading', { name: 'My account' })).toBeInTheDocument();
    expect(link).toHaveAttribute('aria-current', 'page');
  });

  it('shows the details and roles', async () => {
    open();

    await screen.findByText('Nile Clinic');
    expect(row('Name')).toHaveTextContent('Dr Hana Adel');
    expect(row('Email').querySelector('bdi[dir="ltr"]')).toHaveTextContent('hana@example.com');
    expect(row('Clinic')).toHaveTextContent('Nile Clinic');
    expect(row('Roles')).toHaveTextContent('Admin, since 3 December 2026Doctor (Neurology), since 3 December 2026');
  });

  it('reads right in Arabic', async () => {
    open(['DOCTOR'], {}, 'ar');

    expect(await screen.findByRole('heading', { name: 'حسابي' })).toBeInTheDocument();
    await screen.findByText('Nile Clinic');
    expect(row('الأدوار')).toHaveTextContent('طبيب (Neurology)، من 3 ديسمبر 2026');
    expect(screen.getByText('آخر تغيير 24 ديسمبر 2026، برابط عمله Mona Adel.')).toBeInTheDocument();
    expect(screen.getByText('لو ماطلبتش الرابط ده، بلّغ مسؤول تاني في العيادة.')).toBeInTheDocument();
    for (const label of ['كلمة المرور الحالية', 'كلمة المرور الجديدة', 'كلمة المرور الجديدة تاني']) {
      expect(screen.getByLabelText(label)).toBeInTheDocument();
    }
    expect(screen.getByText('هتفضل داخل هنا، وهتخرج من أي جهاز تاني.')).toBeInTheDocument();
  });

  it('is there for the administrator of a clinic in review', async () => {
    const { view } = open(['ADMIN', 'DOCTOR'], {
      '/api/v1/clinic/status': () => json(200, { verification_status: 'PENDING', created_at: '2026-11-01T09:00:00Z' }),
    });
    expect(await screen.findByText('Nile Clinic')).toBeInTheDocument();
    expect(view.path()).toBe('/staff/account');
  });

  it('offers to try again after an error', async () => {
    let down = true;
    open(['NURSE'], { [PROFILE]: () => (down ? json(500, { code: 'INTERNAL' }) : json(200, HANA)) });
    const again = await screen.findByRole('button', { name: 'Try again' });
    down = false;
    await userEvent.click(again);
    expect(await screen.findByText('Nile Clinic')).toBeInTheDocument();
  });
});

describe('the note about the last change', () => {
  it('names who made the link, and says what to do about it', async () => {
    open();
    expect(await screen.findByText('Last changed on 24 December 2026, with a link made by Mona Adel.')).toBeInTheDocument();
    expect(screen.getByText("If you didn't ask for that link, tell another admin at your clinic.")).toBeInTheDocument();
  });

  it('gives only the date of your own change', async () => {
    open(['NURSE'], { [PROFILE]: () => json(200, { ...HANA, password_link_by: undefined }) });
    expect(await screen.findByText('Last changed on 24 December 2026.')).toBeInTheDocument();
    expect(screen.queryByText(/didn't ask/)).not.toBeInTheDocument();
  });

  it('says nothing for a password set before it was recorded', async () => {
    open(['NURSE'], { [PROFILE]: () => json(200, { ...HANA, password_changed_at: undefined, password_link_by: undefined }) });
    await screen.findByText('Nile Clinic');
    expect(screen.queryByText(/Last changed/)).not.toBeInTheDocument();
    expect(screen.queryByText(/didn't ask/)).not.toBeInTheDocument();
  });
});

describe('changing the password', () => {
  // A screen reader speaks what appears inside a status that was there before, not one that appears filled.
  it('has its status line in the page from the start', async () => {
    const css = readFileSync('src/styles/admin.css', 'utf8');
    open();
    await screen.findByLabelText('Current password');
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
    expect(css.match(/[^}]*\.account-done[^{]*\{[^}]*\}/g)!.join()).not.toMatch(/display:\s*none/);
  });

  it('says what is wrong at each field, and sends nothing', async () => {
    const { fetchMock } = open();
    await screen.findByLabelText('Current password');

    await userEvent.click(submit());
    expect(current()).toHaveAccessibleDescription('Required.');
    expect(current()).toHaveFocus();
    expect(next()).toHaveAccessibleDescription('The password needs at least 8 letters or digits.');

    await fill(OLD, 'é'.repeat(37));
    await userEvent.click(submit());
    expect(next()).toHaveAccessibleDescription('That password is too long. Choose a shorter one.');
    expect(next()).toHaveFocus();

    await fill(OLD, NEW, `${NEW}x`);
    await userEvent.click(submit());
    expect(again()).toHaveAccessibleDescription("The two passwords don't match.");
    expect(again()).toHaveFocus();
    expect(requestsTo(fetchMock, CHANGE)).toHaveLength(0);
  });

  it('a wrong current password shows at its field, and the new ones stay', async () => {
    const { view } = open(['DOCTOR'], { [CHANGE]: () => json(400, { code: 'CURRENT_PASSWORD_WRONG' }) });
    await fill('not-this-one');
    await userEvent.click(submit());

    await waitFor(() => expect(current()).toHaveAccessibleDescription("The current password isn't right."));
    await waitFor(() => expect(current()).toHaveFocus());
    expect(next()).toHaveValue(NEW);
    expect(again()).toHaveValue(NEW);
    expect(view.path()).toBe('/staff/account');
  });

  // The five tries come back together, ten minutes later: "a minute" would only bring the next refusal.
  it('says how long to wait after too many tries', async () => {
    open(['DOCTOR'], { [CHANGE]: () => json(429, { code: 'RATE_LIMITED' }) });
    await fill();
    await userEvent.click(submit());
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts. Try again in 10 minutes.');
    expect(next()).toHaveValue(NEW);
  });

  it('two quick taps ask once; then it says so, empties the fields and drops the warning', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = open(['DOCTOR'], { [CHANGE]: () => new Promise<Response>((r) => (answer = r)) });
    await fill();
    const button = submit();
    fireEvent.click(button);
    fireEvent.click(button);
    await waitFor(() => expect(requestsTo(fetchMock, CHANGE)).toHaveLength(1));
    expect(JSON.parse(String(requestsTo(fetchMock, CHANGE)[0].body))).toEqual({ current_password: OLD, new_password: NEW });
    answer(changed());

    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Your password is changed.'));
    for (const field of [current(), next(), again()]) expect(field).toHaveValue('');
    expect(screen.getByText(`Last changed on ${formatDate(new Date().toISOString(), 'en')}.`)).toBeInTheDocument();
    expect(screen.queryByText(/didn't ask/)).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, CHANGE)).toHaveLength(1);
  });

  // Review Focus 4: the 15 minutes of the access token are over while someone types.
  it('goes through after one renewal when the session ran out while typing', async () => {
    let renewals = 0;
    const { fetchMock } = open(['DOCTOR'], {
      '/api/v1/auth/refresh': () => json(200, { access_token: token(`r${++renewals}`), expires_in: 900 }),
      [CHANGE]: (_body, init) =>
        new Headers(init.headers).get('Authorization') === `Bearer ${token('r2')}` ? changed() : json(401, { code: 'UNAUTHORIZED' }),
    });
    await fill();
    await userEvent.click(submit());

    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Your password is changed.'));
    expect(requestsTo(fetchMock, CHANGE)).toHaveLength(2);
    expect(renewals).toBe(2);
  });

  it('leads to the sign-in when the session is over', async () => {
    let renewals = 0;
    const { view, fetchMock } = open(['DOCTOR'], {
      '/api/v1/auth/refresh': () => json(200, { access_token: token(`r${++renewals}`), expires_in: 900 }),
      '/api/v1/auth/logout': () => json(200, {}),
      [CHANGE]: () => json(401, { code: 'SESSION_REVOKED' }),
    });
    await fill();
    await userEvent.click(submit());

    await waitFor(() => expect(view.path()).toBe('/staff/login'));
    expect(requestsTo(fetchMock, CHANGE)).toHaveLength(2);
  });

  it('leaves the password in no address, storage or console', async () => {
    const logs = (['log', 'info', 'warn', 'error', 'debug'] as const).map((m) => vi.spyOn(console, m));
    const { view, fetchMock } = open(['DOCTOR'], { [CHANGE]: changed });
    await fill();
    await userEvent.click(submit());
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Your password is changed.'));

    const seen = [
      view.path(), view.search(), view.hash(),
      JSON.stringify({ ...localStorage }), JSON.stringify({ ...sessionStorage }),
      ...fetchMock.mock.calls.map(([url]) => String(url)),
      ...logs.flatMap((log) => log.mock.calls.map(String)),
    ].join('\n');
    expect(seen).not.toContain(OLD);
    expect(seen).not.toContain(NEW);
  });
});
