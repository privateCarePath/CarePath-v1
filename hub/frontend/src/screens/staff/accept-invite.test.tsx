import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { resetTurnstileLoaderForTests, TURNSTILE_HEADER, type TurnstileRenderOptions } from '../../lib/turnstile';
import { backend, json, requestsTo } from '../../test-backend';
import { renderAt } from '../../test-utils';
import { readInviteToken } from './AcceptInvite';

// Accepting a staff invitation (roadmap A9; legacy PR #120, screens/auth/AcceptInvite.tsx).
// An admin invites, hands over the link ({APP_BASE_URL}/invite#token=…, D14), and the invitee
// sets a password here. The token travels in the fragment, so no server or proxy logs it, and it
// must not linger in the address bar once read.

const ACCEPT = '/api/v1/auth/accept-invite';
const LOGOUT = '/api/v1/auth/logout';
const ISSUED = {
  token: 'access-from-accept',
  expires_in: 900,
  user: { id: 9, facility_id: 3, full_name: 'Dr. Hany', email: 'hany@clinic.test', active: true },
};
const GOOD_PASSWORD = 'Audit-Passw0rd!';

function refusal(status: number, code: string, extra: Record<string, unknown> = {}) {
  return json(status, { timestamp: '2026-12-08T10:00:00Z', status, error: 'x', message: 'x', code, ...extra });
}

async function choosePassword(password: string, confirm = password) {
  await userEvent.type(screen.getByLabelText('New password'), password);
  await userEvent.type(screen.getByLabelText('Type it again'), confirm);
  await userEvent.click(screen.getByRole('button', { name: 'Activate account' }));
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

describe('reading the invite token', () => {
  it('takes the token from the fragment', () => {
    expect(readInviteToken('#token=abc-123_XYZ')).toBe('abc-123_XYZ');
  });

  it('decodes a token the link percent-encoded', () => {
    expect(readInviteToken('#token=abc%2B%2F%3D')).toBe('abc+/=');
  });

  it('finds nothing when the fragment has no token', () => {
    expect(readInviteToken('')).toBeNull();
    expect(readInviteToken('#other=1')).toBeNull();
    expect(readInviteToken('#token=')).toBeNull();
    expect(readInviteToken('#token=%20%20')).toBeNull();
  });
});

describe('the invitation page', () => {
  it('opens in a live build, and drops the token from the address bar as soon as it is read', () => {
    const view = renderAt('/invite#token=secret-token', { live: true, locale: 'en' });

    expect(screen.getByRole('heading', { name: 'Set your password' })).toBeInTheDocument();
    expect(view.path()).toBe('/invite');
    expect(view.hash()).toBe('');
  });

  it('opens in a mock build too', () => {
    const view = renderAt('/invite#token=t1', { locale: 'en' });
    expect(view.path()).toBe('/invite');
    expect(screen.getByRole('heading', { name: 'Set your password' })).toBeInTheDocument();
  });

  it('explains an incomplete link and offers the sign-in instead of a form', () => {
    renderAt('/invite', { live: true, locale: 'en' });

    expect(screen.getByRole('heading', { name: 'This invitation link is incomplete' })).toBeInTheDocument();
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/staff/login');
  });

  it('activates the account with the token and the chosen password, and revokes the session that came with it', async () => {
    const fetchMock = backend({ [ACCEPT]: () => json(200, ISSUED), [LOGOUT]: () => json(200, { message: 'Logged out' }) });
    const view = renderAt('/invite#token=t-ok', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('heading', { name: 'Your account is active' })).toBeInTheDocument();
    expect(JSON.parse(String(requestsTo(fetchMock, ACCEPT)[0].body))).toEqual({ token: 't-ok', password: GOOD_PASSWORD });
    expect(staffAuth.hasSession()).toBe(false);
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(1);

    await userEvent.click(screen.getByRole('link', { name: 'Go to sign in' }));
    expect(view.path()).toBe('/staff/login');
  });

  it('refuses mismatched passwords without calling the server', async () => {
    const fetchMock = backend({});
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD, 'Different-Passw0rd!');

    expect(screen.getByText("The two passwords don't match.")).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('refuses a password shorter than 8 characters without calling the server', async () => {
    const fetchMock = backend({});
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword('short');

    expect(screen.getByText('The password needs at least 8 letters or digits.')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('counts the 72-character limit in bytes, as bcrypt does, so 37 accented letters are too long', async () => {
    const fetchMock = backend({});
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword('é'.repeat(37)); // 37 characters, 74 UTF-8 bytes

    expect(screen.getByText('That password is too long. Choose a shorter one.')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('says a used or expired link is no longer valid', async () => {
    backend({ [ACCEPT]: () => refusal(400, 'INVITE_INVALID') });
    renderAt('/invite#token=t-used', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('alert')).toHaveTextContent('This invitation link is no longer valid.');
  });

  it('treats a token the server rejects as malformed as an invalid link', async () => {
    backend({ [ACCEPT]: () => refusal(400, 'VALIDATION_ERROR', { field_errors: { token: 'size must be between 0 and 200' } }) });
    renderAt('/invite#token=t-bad', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('alert')).toHaveTextContent('This invitation link is no longer valid.');
  });

  it('explains that the clinic is awaiting verification, which leaves the link usable later', async () => {
    backend({ [ACCEPT]: () => refusal(403, 'FACILITY_NOT_VERIFIED') });
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('alert')).toHaveTextContent("This clinic hasn't been verified yet");
  });

  it('asks to wait when the server is rate limiting', async () => {
    backend({ [ACCEPT]: () => refusal(429, 'RATE_LIMITED', {}) });
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts.');
  });

  it('reports a lost connection as a network problem', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    renderAt('/invite#token=t1', { live: true, locale: 'en' });

    await choosePassword(GOOD_PASSWORD);

    expect(await screen.findByRole('alert')).toHaveTextContent("We couldn't reach the server.");
  });

  it("solves the challenge under the backend's accept-invite action and sends its token", async () => {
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
    const fetchMock = backend({ [ACCEPT]: () => json(200, ISSUED), [LOGOUT]: () => json(200, { message: 'Logged out' }) });
    renderAt('/invite#token=t-ok', { live: true, locale: 'en' });

    await waitFor(() => expect(widgets.length).toBeGreaterThan(0));
    expect(widgets.at(-1)?.action).toBe('accept-invite');
    expect(screen.getByRole('button', { name: 'Activate account' })).toBeDisabled();
    act(() => widgets.at(-1)?.callback?.('ts-token'));
    await choosePassword(GOOD_PASSWORD);

    await waitFor(() => expect(requestsTo(fetchMock, ACCEPT)).toHaveLength(1));
    const headers = requestsTo(fetchMock, ACCEPT)[0].headers as Record<string, string>;
    expect(headers[TURNSTILE_HEADER]).toBe('ts-token');
  });
});
