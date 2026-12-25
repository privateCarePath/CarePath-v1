import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { formatDate } from '../../lib/dates';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza' };

function b64url(text: string) {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function jwt(staffTypes: string[], sub = 7) {
  return `${b64url('{"alg":"HS256"}')}.${b64url(JSON.stringify({ sub: String(sub), facility_id: 3, staff_types: staffTypes }))}.sig`;
}

const ROSTER = [
  { staff_role_id: 1, user_id: 7, person_id: 2, full_name: 'Dr. Mona Adel', staff_type: 'ADMIN', specialty: null, job_title: null, joined_at: '2026-11-01T10:00:00Z' },
  { staff_role_id: 2, user_id: 7, person_id: 2, full_name: 'Dr. Mona Adel', staff_type: 'DOCTOR', specialty: 'Pediatrics', job_title: null, joined_at: '2026-11-01T10:00:00Z' },
  { staff_role_id: 3, user_id: 8, person_id: 3, full_name: 'Hoda Nabil', staff_type: 'NURSE', specialty: null, job_title: null, joined_at: '2026-11-05T10:00:00Z' },
  { staff_role_id: 4, user_id: 9, person_id: 4, full_name: 'Samir Fawzy', staff_type: 'ADMIN', specialty: null, job_title: null, joined_at: '2026-11-07T10:00:00Z' },
];

function pending(expiresInHours: number | null) {
  const expires = expiresInHours === null ? null : new Date(Date.now() + expiresInHours * 3_600_000 - 60_000).toISOString();
  return [
    { staff_role_id: 10, user_id: 12, person_id: 9, staff_type: 'NURSE', full_name: 'Aya Hassan', email: 'aya@nile.test', specialty: null, job_title: null, invited_at: '2026-12-15T10:00:00Z', invite_expires_at: expires },
    { staff_role_id: 11, user_id: 12, person_id: 9, staff_type: 'RECEPTIONIST', full_name: 'Aya Hassan', email: 'aya@nile.test', specialty: null, job_title: null, invited_at: '2026-12-15T10:00:00Z', invite_expires_at: expires },
    { staff_role_id: 12, user_id: 13, person_id: 10, staff_type: 'DOCTOR', full_name: 'Dr. Karim Saad', email: 'karim@nile.test', specialty: 'ENT', job_title: null, invited_at: '2026-12-01T10:00:00Z', invite_expires_at: null },
  ];
}

const FORMER = [{ person_id: 5, full_name: 'Dr. Laila Omar', email: 'laila@nile.test', roles: ['DOCTOR', 'ADMIN'] }];

const VERIFIED = { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' };
const PENDING = { verification_status: 'PENDING', created_at: '2026-12-10T09:00:00Z' };

const USER = { id: 7, facility_id: 3, full_name: 'Dr. Mona Adel', email: 'mona@nile.test', active: true };

/** Lands on /staff signed in as a clinic member whose token carries these staff types. */
async function signInAs(staffTypes: string[], handlers: Record<string, Handler> = {}) {
  const fetchMock = backend({
    '/api/v1/facilities/search': () => json(200, [NILE]),
    '/api/v1/auth/login': () => json(200, { token: jwt(staffTypes), expires_in: 900, user: USER }),
    '/api/v1/clinic/staff': () => json(200, ROSTER),
    '/api/v1/clinic/staff/pending': () => json(200, pending(5)),
    '/api/v1/clinic/staff/former': () => json(200, FORMER),
    '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
    '/api/v1/clinic/status': () => json(200, VERIFIED),
    ...handlers,
  });
  const view = renderAt('/staff/login', { live: true, locale: 'en' });
  await userEvent.type(screen.getByLabelText('Clinic'), 'nile');
  await userEvent.click(await screen.findByRole('button', { name: /Nile Family Clinic/ }));
  await userEvent.type(screen.getByLabelText('Email'), 'mona@nile.test');
  await userEvent.type(screen.getByLabelText('Password'), 'pw-123456');
  await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
  await waitFor(() => expect(view.path()).not.toBe('/staff/login'));
  return { fetchMock, view };
}

/** An owner-doctor (admin and doctor) lands on Patients, then opens the Staff tab. */
async function adminReady(handlers: Record<string, Handler> = {}) {
  const out = await signInAs(['ADMIN', 'DOCTOR'], handlers);
  await waitFor(() => expect(out.view.path()).toBe('/staff/patients'));
  await userEvent.click(within(screen.getByRole('navigation')).getByRole('link', { name: 'Staff' }));
  await within(await screen.findByRole('table')).findByText('Hoda Nabil');
  return out;
}

function rowOf(name: string) {
  return within(screen.getByRole('table')).getByText(name).closest('tr')!;
}

beforeEach(() => {
  staffAuth.clear();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

describe('clinic admin', () => {
  it('a member with no role in the token keeps the placeholder', async () => {
    await signInAs([]);

    expect(await screen.findByRole('heading', { name: 'Signed in' })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: /Active/ })).not.toBeInTheDocument();
  });

  it('admins see Active and Invites tabs with counts', async () => {
    await adminReady();

    expect(screen.getByRole('heading', { name: 'Staff' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Active/ })).toHaveTextContent('3');
    expect(screen.getByRole('tab', { name: /Invites/ })).toHaveTextContent('2');
    expect(screen.getByRole('link', { name: /Staff/ })).toHaveAttribute('aria-current', 'page');
    expect(screen.getAllByText(/Nile Family Clinic/).length).toBeGreaterThan(0);
  });

  it('groups a person\'s roles into one row ("Admin · Doctor")', async () => {
    await adminReady();

    expect(within(screen.getByRole('table')).getAllByText('Dr. Mona Adel')).toHaveLength(1);
    const row = within(rowOf('Dr. Mona Adel'));
    expect(row.getByText('Admin · Doctor')).toBeInTheDocument();
    expect(row.getByText('Pediatrics')).toBeInTheDocument();
    expect(row.getByText('You')).toBeInTheDocument();
  });

  it('invite: roles are checkboxes; Doctor requires a specialty; sends staff_types', async () => {
    let posted: Record<string, unknown> | undefined;
    const { fetchMock } = await adminReady({
      '/api/v1/users/invite': (body) => {
        posted = body;
        return json(201, { user_id: 20, staff_role_id: 30, invite_url: 'https://app.test/invite#token=new20', expires_at: '2026-12-20T10:00:00Z' });
      },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog', { name: 'Invite staff' }));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Dr. Omar Lotfy' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'omar@nile.test' } });

    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));
    expect(d.getByText('Choose at least one role.')).toBeInTheDocument();

    fireEvent.click(d.getByRole('checkbox', { name: 'Nurse' }));
    fireEvent.click(d.getByRole('checkbox', { name: 'Doctor' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));
    expect(d.getByText('Enter the specialty.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/users/invite')).toHaveLength(0);

    fireEvent.change(d.getByLabelText('Specialty'), { target: { value: 'Dermatology' } });
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    await waitFor(() => expect(posted).toBeDefined());
    expect(posted).toEqual({ full_name: 'Dr. Omar Lotfy', email: 'omar@nile.test', staff_types: ['DOCTOR', 'NURSE'], specialty: 'Dermatology' });
  });

  it('invite: shows the link panel', async () => {
    await adminReady({
      '/api/v1/users/invite': () =>
        json(201, { user_id: 20, staff_role_id: 30, invite_url: 'https://app.test/invite#token=new20', expires_at: '2026-12-20T10:00:00Z' }),
    });
    fireEvent.click(screen.getByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Salma' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'salma@nile.test' } });
    fireEvent.click(d.getByRole('checkbox', { name: 'Receptionist' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    expect(await screen.findByDisplayValue('https://app.test/invite#token=new20')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy link' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(screen.queryByDisplayValue(/new20/)).not.toBeInTheDocument());
  });

  it('invite: a taken email is shown on the email field', async () => {
    await adminReady({ '/api/v1/users/invite': () => json(409, { code: 'EMAIL_TAKEN' }) });
    fireEvent.click(screen.getByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Salma' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'salma@nile.test' } });
    fireEvent.click(d.getByRole('checkbox', { name: 'Nurse' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    expect(await d.findByText('This email already has a CarePath account.')).toBeInTheDocument();
  });

  it('invites tab: shows expiry in hours, resend replaces the link, cancel removes the card', async () => {
    let cancelled = false;
    const { fetchMock } = await adminReady({
      '/api/v1/clinic/staff/pending': () => json(200, cancelled ? pending(5).slice(2) : pending(5)),
      '/api/v1/users/12/invite': () =>
        json(201, { user_id: 12, staff_role_id: null, invite_url: 'https://app.test/invite#token=again12', expires_at: '2026-12-20T10:00:00Z' }),
      '/api/v1/clinic/staff/10/cancel': () => new Response(null, { status: 204 }),
      '/api/v1/clinic/staff/11/cancel': () => {
        cancelled = true;
        return new Response(null, { status: 204 });
      },
    });
    fireEvent.click(screen.getByRole('tab', { name: /Invites/ }));

    const ayaCard = screen.getByRole('article', { name: 'Aya Hassan' });
    const aya = within(ayaCard);
    expect(aya.getByText('Nurse · Receptionist')).toBeInTheDocument();
    expect(ayaCard).toHaveTextContent('expires in 5 hours');
    const karim = within(screen.getByRole('article', { name: 'Dr. Karim Saad' }));
    expect(karim.getByText('Expired')).toBeInTheDocument();

    fireEvent.click(aya.getByRole('button', { name: 'Send a new link' }));
    expect(await screen.findByDisplayValue('https://app.test/invite#token=again12')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Done' }));

    fireEvent.click(within(screen.getByRole('article', { name: 'Aya Hassan' })).getByRole('button', { name: 'Cancel invite' }));
    await waitFor(() => expect(screen.queryByRole('article', { name: 'Aya Hassan' })).not.toBeInTheDocument());
    expect(requestsTo(fetchMock, '/api/v1/clinic/staff/10/cancel')).toHaveLength(1);
    expect(requestsTo(fetchMock, '/api/v1/clinic/staff/11/cancel')).toHaveLength(1);
  });

  it('remove: one request removes the person with the reason', async () => {
    const reasons: unknown[] = [];
    const { fetchMock } = await adminReady({
      '/api/v1/clinic/staff/people/2/remove': (body) => {
        reasons.push(body?.reason);
        return new Response(null, { status: 204 });
      },
    });

    fireEvent.click(within(rowOf('Dr. Mona Adel')).getByRole('button', { name: 'Remove' }));
    const d = within(await screen.findByRole('dialog', { name: 'Remove Dr. Mona Adel?' }));
    const confirm = d.getByRole('button', { name: 'Remove' });
    expect(confirm).toBeDisabled();
    fireEvent.click(d.getByLabelText('Left the clinic'));
    fireEvent.click(confirm);

    await waitFor(() => expect(reasons).toEqual(['Left the clinic']));
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/revoke'))).toBe(false);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('remove: explains LAST_ADMIN and keeps the row', async () => {
    const { fetchMock } = await adminReady({
      '/api/v1/clinic/staff': () => json(200, ROSTER.filter((r) => r.user_id !== 9)),
      '/api/v1/clinic/staff/people/2/remove': () => json(409, { code: 'LAST_ADMIN' }),
    });

    fireEvent.click(within(rowOf('Dr. Mona Adel')).getByRole('button', { name: 'Remove' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.click(d.getByLabelText('Left the clinic'));
    fireEvent.click(d.getByRole('button', { name: 'Remove' }));

    expect(await d.findByText('The clinic must keep at least one admin.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/clinic/staff/people/2/remove')).toHaveLength(1);
    expect(within(screen.getByRole('table')).getByText('Dr. Mona Adel')).toBeInTheDocument();
  });

  it('remove: a person changed meanwhile says the list changed', async () => {
    await adminReady({ '/api/v1/clinic/staff/people/3/remove': () => json(409, { code: 'STAFF_ROLE_NOT_ACTIVE' }) });

    fireEvent.click(within(rowOf('Hoda Nabil')).getByRole('button', { name: 'Remove' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.click(d.getByLabelText('Left the clinic'));
    fireEvent.click(d.getByRole('button', { name: 'Remove' }));

    expect(await d.findByText('The list changed. This is how it stands now.')).toBeInTheDocument();
  });

  it('disables the action while the request is in flight', async () => {
    const { fetchMock } = await adminReady({
      '/api/v1/clinic/staff/people/3/remove': () => new Promise<Response>(() => undefined),
    });

    fireEvent.click(within(rowOf('Hoda Nabil')).getByRole('button', { name: 'Remove' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.click(d.getByLabelText('Left the clinic'));
    const confirm = d.getByRole('button', { name: 'Remove' });
    fireEvent.click(confirm);
    fireEvent.click(confirm);

    await waitFor(() => expect(confirm).toBeDisabled());
    expect(requestsTo(fetchMock, '/api/v1/clinic/staff/people/3/remove')).toHaveLength(1);
  });

  it("after a reload, shows the person's name from /users/{id}", async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    const fetchMock = backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['ADMIN']), expires_in: 900 }),
      '/api/v1/users/7': () => json(200, USER),
      '/api/v1/clinic/staff': () => json(200, ROSTER),
      '/api/v1/clinic/staff/pending': () => json(200, pending(5)),
      '/api/v1/clinic/status': () => json(200, VERIFIED),
    });
    renderAt('/staff', { live: true, locale: 'en' });

    const header = within(await screen.findByRole('banner'));
    expect(await header.findByText('Dr. Mona Adel')).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/users/7')).toHaveLength(1);
  });

  it('in Arabic, the tabs and the roles read right', async () => {
    // A signed-in admin reloads the page in Arabic.
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['ADMIN']), expires_in: 900 }),
      '/api/v1/users/7': () => json(200, USER),
      '/api/v1/clinic/staff': () => json(200, ROSTER),
      '/api/v1/clinic/staff/pending': () => json(200, pending(5)),
    });
    renderAt('/staff', { live: true, locale: 'ar' });

    expect(await screen.findByRole('heading', { name: 'الموظفون' })).toBeInTheDocument();
    await within(await screen.findByRole('table')).findByText('Hoda Nabil');
    expect(within(rowOf('Dr. Mona Adel')).getByText('مسؤول · طبيب')).toBeInTheDocument();
  });
});

describe('former staff', () => {
  const AGAIN = '/api/v1/clinic/staff/people/5/invite';
  const openTab = () => fireEvent.click(screen.getByRole('tab', { name: /Former/ }));

  it('names lead to the page of that person', async () => {
    await adminReady();
    expect(within(rowOf('Hoda Nabil')).getByRole('link', { name: 'Hoda Nabil' })).toHaveAttribute('href', '/staff/team/3');
  });

  it('a third tab lists them with their email and earlier roles', async () => {
    await adminReady();
    expect(screen.getByRole('tab', { name: /Former/ })).toHaveTextContent('1');

    openTab();

    expect(screen.getByText('People who used to work here. You can invite them again with the same email.')).toBeInTheDocument();
    const row = within(rowOf('Dr. Laila Omar'));
    expect(row.getByText('laila@nile.test').closest('bdi')).toHaveAttribute('dir', 'ltr');
    expect(row.getByText('Admin · Doctor')).toBeInTheDocument();
    expect(row.queryByRole('link')).not.toBeInTheDocument();
  });

  it('says when there are none', async () => {
    await adminReady({ '/api/v1/clinic/staff/former': () => json(200, []) });
    openTab();
    expect(screen.getByText('No former staff.')).toBeInTheDocument();
  });

  it('a failed read of them leaves the other tabs working', async () => {
    let reads = 0;
    await adminReady({ '/api/v1/clinic/staff/former': () => (++reads === 1 ? json(500, { code: 'INTERNAL' }) : json(200, FORMER)) });
    openTab();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Dr. Laila Omar')).toBeInTheDocument();
  });

  it('invite again: keeps the name and email, asks for the roles, and moves them to Invites', async () => {
    let posted: unknown;
    await adminReady({
      '/api/v1/clinic/staff/former': () => json(200, posted ? [] : FORMER),
      '/api/v1/clinic/staff/pending': () =>
        json(200, posted ? [{ staff_role_id: 40, user_id: 15, person_id: 5, staff_type: 'DOCTOR', full_name: 'Dr. Laila Omar', email: 'laila@nile.test', specialty: 'ENT', job_title: null, invited_at: '2026-12-24T10:00:00Z', invite_expires_at: '2026-12-27T10:00:00Z' }] : []),
      [AGAIN]: (body) => {
        posted = body;
        return json(201, { user_id: 15, staff_role_id: 40, invite_url: 'https://app.test/invite#token=again5', expires_at: '2026-12-27T10:00:00Z' });
      },
    });
    openTab();
    fireEvent.click(within(rowOf('Dr. Laila Omar')).getByRole('button', { name: 'Invite again' }));

    const d = within(await screen.findByRole('dialog', { name: 'Invite again' }));
    expect(d.getByText('Dr. Laila Omar')).toBeInTheDocument();
    expect(d.getByText('laila@nile.test')).toBeInTheDocument();
    expect(d.queryByRole('textbox')).not.toBeInTheDocument();
    for (const box of d.getAllByRole('checkbox')) expect(box).not.toBeChecked();

    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));
    expect(d.getByText('Choose at least one role.')).toBeInTheDocument();
    fireEvent.click(d.getByRole('checkbox', { name: 'Doctor' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));
    expect(d.getByLabelText('Specialty')).toHaveAccessibleDescription(
      'If this differs from their last specialty here, CarePath checks their licence again. Enter the specialty.',
    );
    expect(posted).toBeUndefined();

    fireEvent.change(d.getByLabelText('Specialty'), { target: { value: ' ENT ' } });
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));
    expect(await screen.findByDisplayValue('https://app.test/invite#token=again5')).toBeInTheDocument();
    expect(posted).toEqual({ staff_types: ['DOCTOR'], specialty: 'ENT' });

    fireEvent.click(screen.getByRole('button', { name: 'Done' }));
    expect(await screen.findByText('No former staff.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('tab', { name: /Invites/ }));
    expect(screen.getByRole('article', { name: 'Dr. Laila Omar' })).toBeInTheDocument();
  });

  it('invite again: someone else did it first', async () => {
    let done = false;
    await adminReady({
      '/api/v1/clinic/staff/former': () => json(200, done ? [] : FORMER),
      [AGAIN]: () => {
        done = true;
        return json(409, { code: 'STAFF_STILL_HERE' });
      },
    });
    openTab();
    fireEvent.click(within(rowOf('Dr. Laila Omar')).getByRole('button', { name: 'Invite again' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.click(d.getByRole('checkbox', { name: 'Nurse' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    expect(await d.findByRole('alert')).toHaveTextContent('The list changed.');
    fireEvent.click(d.getByRole('button', { name: 'Back' }));
    expect(await screen.findByText('No former staff.')).toBeInTheDocument();
  });

  it('invite: the email of a former member points to the Former tab', async () => {
    await adminReady({ '/api/v1/users/invite': () => json(409, { code: 'FORMER_STAFF_EMAIL' }) });
    fireEvent.click(screen.getByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Salma' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'laila@nile.test' } });
    fireEvent.click(d.getByRole('checkbox', { name: 'Nurse' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    await waitFor(() =>
      expect(d.getByLabelText('Email')).toHaveAccessibleDescription(
        `This email belongs to someone who used to work here. If it's the same person, invite them from "Former". If not, use a different email.`,
      ),
    );
  });

  it('in Arabic, a date keeps its order', async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['ADMIN']), expires_in: 900 }),
      '/api/v1/users/7': () => json(200, USER),
      '/api/v1/clinic/status': () => json(200, VERIFIED),
      '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
      '/api/v1/clinic/staff': () => json(200, ROSTER),
      '/api/v1/clinic/staff/pending': () => json(200, pending(5)),
      '/api/v1/clinic/staff/former': () => json(200, FORMER),
    });
    renderAt('/staff/team', { live: true, locale: 'ar' });
    fireEvent.click(await screen.findByRole('tab', { name: /الدعوات/ }));
    const card = await screen.findByRole('article', { name: 'Aya Hassan' });
    expect(card).toHaveTextContent('15 ديسمبر 2026');
    for (const el of card.querySelectorAll('[dir="ltr"]')) expect(el).not.toHaveTextContent('ديسمبر');
  });
});

describe('pending clinic', () => {
  const pendingStatus = { '/api/v1/clinic/status': () => json(200, PENDING) };

  it('pending clinic: the owner lands on Team with the waiting banner', async () => {
    const { view, fetchMock } = await signInAs(['ADMIN', 'DOCTOR'], pendingStatus);

    await waitFor(() => expect(view.path()).toBe('/staff/team'));
    const banner = await screen.findByText(/waiting for review since/);
    expect(banner).toHaveTextContent(formatDate(PENDING.created_at, 'en'));
    const nav = within(screen.getByRole('navigation'));
    expect(nav.queryByRole('link', { name: 'Patients' })).not.toBeInTheDocument();
    expect(nav.getByRole('link', { name: 'Staff' })).toBeInTheDocument();
    // Only Active and Invites work in a clinic in review, and a person has no page yet.
    expect(screen.getAllByRole('tab')).toHaveLength(2);
    expect(await within(await screen.findByRole('table')).findByText('Hoda Nabil')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Hoda Nabil' })).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/former'))).toBe(false);
  });

  it('pending clinic: patient pages send the owner to Team', async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    const fetchMock = backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['ADMIN', 'DOCTOR']), expires_in: 900 }),
      '/api/v1/users/7': () => json(200, USER),
      '/api/v1/clinic/staff': () => json(200, ROSTER),
      '/api/v1/clinic/staff/pending': () => json(200, pending(5)),
      ...pendingStatus,
    });
    const view = renderAt('/staff/patients', { live: true, locale: 'en' });

    await waitFor(() => expect(view.path()).toBe('/staff/team'));
    expect(await screen.findByText(/waiting for review since/)).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes('/patients'))).toBe(false);
  });

  it('pending clinic: the invite panel says the link works once the clinic is verified', async () => {
    await signInAs(['ADMIN'], {
      ...pendingStatus,
      '/api/v1/users/invite': () =>
        json(201, { user_id: 20, staff_role_id: 30, invite_url: 'https://app.test/invite#token=new20', expires_at: '2026-12-20T10:00:00Z' }),
    });
    fireEvent.click(await screen.findByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Salma' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'salma@nile.test' } });
    fireEvent.click(d.getByRole('checkbox', { name: 'Doctor' }));
    fireEvent.change(d.getByLabelText('Specialty'), { target: { value: 'ENT' } });
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    expect(await screen.findByDisplayValue('https://app.test/invite#token=new20')).toBeInTheDocument();
    expect(within(screen.getByRole('dialog')).getByText(/works once it is verified/)).toBeInTheDocument();
  });

  // Review #7 finding F2: an admin joins a pending clinic at once; the note must not say otherwise.
  it('pending clinic: an admin invite says the admin can join now', async () => {
    await signInAs(['ADMIN'], {
      ...pendingStatus,
      '/api/v1/users/invite': () =>
        json(201, { user_id: 21, staff_role_id: 31, invite_url: 'https://app.test/invite#token=new21', expires_at: '2026-12-20T10:00:00Z' }),
    });
    fireEvent.click(await screen.findByRole('button', { name: 'Invite staff' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Hany' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'hany@nile.test' } });
    fireEvent.click(d.getByRole('checkbox', { name: 'Admin' }));
    fireEvent.click(d.getByRole('button', { name: 'Create invite' }));

    expect(await screen.findByDisplayValue('https://app.test/invite#token=new21')).toBeInTheDocument();
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByText(/can join now/)).toBeInTheDocument();
    expect(dialog.queryByText(/works once it is verified/)).not.toBeInTheDocument();
  });

  it('pending clinic: once verified, the next page change shows Patients', async () => {
    let verified = false;
    const { view, fetchMock } = await signInAs(['ADMIN', 'DOCTOR'], {
      '/api/v1/clinic/status': () => json(200, verified ? VERIFIED : PENDING),
    });
    await screen.findByText(/waiting for review since/);

    verified = true;
    await userEvent.click(within(screen.getByRole('navigation')).getByRole('link', { name: 'Staff' }));

    expect(await within(screen.getByRole('navigation')).findByRole('link', { name: 'Patients' })).toBeInTheDocument();
    expect(view.path()).toBe('/staff/team');
    // The rest of the Staff page opens with it.
    expect(await screen.findByRole('tab', { name: /Former/ })).toHaveTextContent('1');
    expect(screen.queryByText(/waiting for review/)).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/clinic/status').length).toBeGreaterThanOrEqual(2);
  });

  it('verified clinic: does not re-read the status on every page change', async () => {
    const { fetchMock } = await adminReady();
    await userEvent.click(within(screen.getByRole('navigation')).getByRole('link', { name: 'Patients' }));
    await userEvent.click(within(screen.getByRole('navigation')).getByRole('link', { name: 'Staff' }));

    expect(requestsTo(fetchMock, '/api/v1/clinic/status')).toHaveLength(1);
  });

  it('verified clinic: no banner', async () => {
    await adminReady();

    expect(screen.queryByText(/waiting for review/)).not.toBeInTheDocument();
    expect(within(screen.getByRole('navigation')).getByRole('link', { name: 'Patients' })).toBeInTheDocument();
  });
});
