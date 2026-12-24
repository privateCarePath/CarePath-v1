import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { resetTurnstileLoaderForTests, TURNSTILE_HEADER, type TurnstileRenderOptions } from '../../lib/turnstile';
import { LAST_CLINIC_KEY, STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo } from '../../test-backend';
import { renderAt } from '../../test-utils';

// Staff sign-in against the A2 backend (roadmap A9; legacy auth/Login.tsx and
// onboarding/FacilityLogin.tsx): pick the clinic first, because the token is facility-scoped.

const NILE = { id: 3, name: 'Nile Clinic', type: 'CLINIC', address: 'Giza' };
const SESSION = {
  token: 'access-1',
  expires_in: 900,
  user: { id: 7, facility_id: 3, full_name: 'Dr. Mona', email: 'mona@clinic.test', active: true },
};

async function chooseNileClinic() {
  await userEvent.type(screen.getByLabelText('Clinic'), 'nile');
  await userEvent.click(await screen.findByRole('button', { name: /Nile Clinic/ }));
}

async function fillCredentials(password = 'pw-123456') {
  await userEvent.type(screen.getByLabelText('Email'), 'mona@clinic.test');
  await userEvent.type(screen.getByLabelText('Password'), password);
}

beforeEach(() => {
  localStorage.clear();
  staffAuth.clear();
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  delete window.turnstile;
  resetTurnstileLoaderForTests();
});

describe('which sign-in a build opens', () => {
  it('sends a live build to the staff sign-in, because the backend does not serve the Track B login yet', () => {
    const view = renderAt('/login', { live: true, locale: 'en' });
    expect(view.path()).toBe('/staff/login');
    expect(screen.getByRole('heading', { name: 'Staff sign-in' })).toBeInTheDocument();
  });

  it('keeps the Track B design screens in a mock build', () => {
    const view = renderAt('/login', { locale: 'en' });
    expect(view.path()).toBe('/login');
  });
});

describe('the staff sign-in', () => {
  it('finds the clinic by name, signs in with its facility_id, and lands signed in', async () => {
    const fetchMock = backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(200, SESSION),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    });
    const view = renderAt('/staff/login', { live: true, locale: 'en' });

    await chooseNileClinic();
    await fillCredentials();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    await waitFor(() => expect(view.path()).toBe('/staff'));
    expect(JSON.parse(requestsTo(fetchMock, '/api/v1/facilities/search')[0].body as string)).toEqual({ name: 'nile' });
    expect(JSON.parse(requestsTo(fetchMock, '/api/v1/auth/login')[0].body as string)).toEqual({
      email: 'mona@clinic.test',
      password: 'pw-123456',
      facility_id: 3,
    });
    expect(await screen.findByText(/Nile Clinic/)).toBeInTheDocument();
    expect(screen.getByText(/Dr\. Mona/)).toBeInTheDocument();
  });

  it.each([
    ['sends no email', () => json(200, { password_reset: false })],
    ["can't say whether it sends email", () => json(500, { code: 'INTERNAL' })],
  ])('says who to ask about a forgotten password when the server %s', async (_, options) => {
    const fetchMock = backend({ '/api/v1/auth/options': options });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/auth/options')).toHaveLength(1));
    await act(async () => undefined);
    expect(screen.getByText("Forgot your password? Ask your clinic's admin for a new link.")).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Forgot your password?' })).not.toBeInTheDocument();
  });

  it('leads to the page for a forgotten password when the server sends email', async () => {
    backend({ '/api/v1/auth/options': () => json(200, { password_reset: true }) });
    renderAt('/staff/login', { live: true, locale: 'en' });
    expect(await screen.findByRole('link', { name: 'Forgot your password?' })).toHaveAttribute('href', '/staff/forgot-password');
    expect(screen.queryByText(/Ask your clinic's admin for a new link/)).not.toBeInTheDocument();
  });

  it('cannot be submitted before a clinic is chosen', async () => {
    renderAt('/staff/login', { live: true, locale: 'en' });
    await fillCredentials();
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeDisabled();
  });

  it('says when no clinic matches the name', async () => {
    backend({ '/api/v1/facilities/search': () => json(200, []) });
    renderAt('/staff/login', { live: true, locale: 'en' });

    await userEvent.type(screen.getByLabelText('Clinic'), 'nowhere');

    expect(await screen.findByText('No clinic matches that name.')).toBeInTheDocument();
  });

  it('lets the clinic be changed after choosing it', async () => {
    backend({ '/api/v1/facilities/search': () => json(200, [NILE]) });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();

    await userEvent.click(screen.getByRole('button', { name: 'Change' }));

    expect(screen.getByLabelText('Clinic')).toHaveValue('');
  });

  it('says the email or password is wrong, and clears the password', async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(401, { status: 401, code: 'INVALID_CREDENTIALS' }),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials('wrong-password');

    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect.');
    expect(screen.getByLabelText('Password')).toHaveValue('');
  });

  it("pauses a locked account for the server's Retry-After", async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(429, { status: 429, code: 'ACCOUNT_LOCKED' }, { 'Retry-After': '120' }),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();

    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Sign-in is paused after too many attempts.');
    expect(alert).toHaveTextContent('2:00');
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeDisabled();
  });

  it('explains that a facility awaiting verification cannot sign in yet', async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(403, { status: 403, code: 'FACILITY_NOT_VERIFIED' }),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();

    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent("This clinic hasn't been verified yet");
  });

  it('reports a lost connection as a network problem, not as wrong credentials', async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => Promise.reject(new TypeError('Failed to fetch')),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();

    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent("We couldn't reach the server.");
  });

  it("solves the challenge under the backend's staff-login action and sends its token", async () => {
    vi.stubEnv('VITE_TURNSTILE_SITE_KEY', '1x00000000000000000000AA');
    const widgets: TurnstileRenderOptions[] = [];
    window.turnstile = {
      render: vi.fn((_el: HTMLElement, options: TurnstileRenderOptions) => {
        widgets.push(options);
        return `w${widgets.length}`;
      }),
      reset: vi.fn(),
      remove: vi.fn(),
    };
    const fetchMock = backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(200, SESSION),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();

    await waitFor(() => expect(widgets.length).toBeGreaterThan(0));
    expect(widgets.at(-1)?.action).toBe('staff-login');
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeDisabled();
    act(() => widgets.at(-1)?.callback?.('ts-token'));
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/auth/login')).toHaveLength(1));
    const headers = requestsTo(fetchMock, '/api/v1/auth/login')[0].headers as Record<string, string>;
    expect(headers[TURNSTILE_HEADER]).toBe('ts-token');
  });
});

describe('the last clinic used on this device', () => {
  it('opens with the last clinic used on this device', async () => {
    localStorage.setItem(LAST_CLINIC_KEY, JSON.stringify({ id: 3, name: 'Nile Clinic', address: 'Giza' }));
    const fetchMock = backend({});
    renderAt('/staff/login', { live: true, locale: 'ar' });

    expect(await screen.findByText('Nile Clinic')).toBeInTheDocument();
    expect(screen.getByText('Giza')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'تغيير' })).toBeInTheDocument();
    expect(screen.queryByText('مستنية المراجعة')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/facilities/search')).toHaveLength(0);
  });

  it('sign-in stores only id, name and address', async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [{ ...NILE, verification_status: 'VERIFIED' }]),
      '/api/v1/auth/login': () => json(200, SESSION),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    });
    const view = renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(view.path()).toBe('/staff'));

    const stored = JSON.parse(localStorage.getItem(LAST_CLINIC_KEY) ?? 'null') as Record<string, unknown>;
    expect(Object.keys(stored).sort()).toEqual(['address', 'id', 'name']);
    expect(stored).toEqual({ id: 3, name: 'Nile Clinic', address: 'Giza' });
  });

  it('sign-out keeps the last clinic', async () => {
    backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(200, SESSION),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
      '/api/v1/auth/logout': () => json(200, { status: 'logged_out' }),
    });
    const view = renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(view.path()).toBe('/staff'));

    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));

    await waitFor(() => expect(view.path()).toBe('/staff/login'));
    expect(JSON.parse(localStorage.getItem(LAST_CLINIC_KEY) ?? 'null')).toEqual({ id: 3, name: 'Nile Clinic', address: 'Giza' });
    expect(screen.getByRole('button', { name: 'Change' })).toBeInTheDocument();
  });

  it.each(['{', '{"id":"x","name":1}'])('opens empty when the stored clinic is unreadable (%s)', async (raw) => {
    localStorage.setItem(LAST_CLINIC_KEY, raw);
    renderAt('/staff/login', { live: true, locale: 'en' });

    expect(screen.getByLabelText('Clinic')).toHaveValue('');
    expect(screen.queryByRole('button', { name: 'Change' })).not.toBeInTheDocument();
  });

  it('Change opens the search', async () => {
    const value = JSON.stringify({ id: 3, name: 'Nile Clinic', address: 'Giza' });
    localStorage.setItem(LAST_CLINIC_KEY, value);
    renderAt('/staff/login', { live: true, locale: 'en' });

    await userEvent.click(screen.getByRole('button', { name: 'Change' }));

    expect(screen.getByLabelText('Clinic')).toHaveValue('');
    expect(screen.getByLabelText('Clinic')).toHaveFocus();
    expect(localStorage.getItem(LAST_CLINIC_KEY)).toBe(value);
  });
});

describe('the signed-in page', () => {
  it('sends someone who is not signed in to the staff sign-in', () => {
    const view = renderAt('/staff', { live: true, locale: 'en' });
    expect(view.path()).toBe('/staff/login');
  });

  it('signs out through the server and returns to the sign-in', async () => {
    const fetchMock = backend({
      '/api/v1/facilities/search': () => json(200, [NILE]),
      '/api/v1/auth/login': () => json(200, SESSION),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
      '/api/v1/auth/logout': () => json(200, { status: 'logged_out' }),
    });
    const view = renderAt('/staff/login', { live: true, locale: 'en' });
    await chooseNileClinic();
    await fillCredentials();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(view.path()).toBe('/staff'));

    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));

    await waitFor(() => expect(view.path()).toBe('/staff/login'));
    expect(requestsTo(fetchMock, '/api/v1/auth/logout')).toHaveLength(1);
    expect(staffAuth.hasSession()).toBe(false);
    expect(localStorage.getItem(STAFF_FACILITY_KEY)).toBeNull();
  });

  it('survives a reload: the refresh cookie restores the session for the remembered clinic', async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: 'access-2', expires_in: 900 }),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    });

    const view = renderAt('/staff', { live: true, locale: 'en' });

    expect(await screen.findByText(/Nile Clinic/)).toBeInTheDocument();
    expect(view.path()).toBe('/staff');
    expect(staffAuth.get()).toBe('access-2');
  });

  it('forgets the remembered clinic when the refresh cookie is refused', async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    backend({ '/api/v1/auth/refresh': () => json(401, { status: 401, code: 'UNAUTHORIZED' }) });

    const view = renderAt('/staff', { live: true, locale: 'en' });

    await waitFor(() => expect(view.path()).toBe('/staff/login'));
    expect(localStorage.getItem(STAFF_FACILITY_KEY)).toBeNull();
  });

  it('sign-in search tags a pending clinic "Waiting for review"', async () => {
    backend({
      '/api/v1/facilities/search': () =>
        json(200, [
          { ...NILE, verification_status: 'VERIFIED' },
          { id: 4, name: 'Delta Clinic', type: 'CLINIC', address: 'Tanta', verification_status: 'PENDING' },
        ]),
    });
    renderAt('/staff/login', { live: true, locale: 'en' });
    await userEvent.type(screen.getByLabelText('Clinic'), 'clinic');

    const delta = await screen.findByRole('button', { name: /Delta Clinic/ });
    expect(delta).toHaveTextContent('Waiting for review');
    expect(screen.getByRole('button', { name: /Nile Clinic/ })).not.toHaveTextContent('Waiting for review');
  });
});

