import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { readLinkToken } from '../../lib/linkToken';
import { resetTurnstileLoaderForTests, TURNSTILE_HEADER, type TurnstileRenderOptions } from '../../lib/turnstile';
import { backend, json, requestsTo } from '../../test-backend';
import { renderAt } from '../../test-utils';
import { openAs } from '../patients/testKit';

// Accepting a staff invitation (roadmap A9; legacy PR #120, screens/auth/AcceptInvite.tsx).
// An admin invites, hands over the link ({APP_BASE_URL}/invite#token=…, D14), and the invitee
// sets a password here. The token travels in the fragment, so no server or proxy logs it, and it
// must not linger in the address bar once read.

const ACCEPT = '/api/v1/auth/accept-invite';
const RESET = '/api/v1/auth/reset-password';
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
    expect(readLinkToken('#token=abc-123_XYZ')).toBe('abc-123_XYZ');
  });

  it('decodes a token the link percent-encoded', () => {
    expect(readLinkToken('#token=abc%2B%2F%3D')).toBe('abc+/=');
  });

  it('finds nothing when the fragment has no token', () => {
    expect(readLinkToken('')).toBeNull();
    expect(readLinkToken('#other=1')).toBeNull();
    expect(readLinkToken('#token=')).toBeNull();
    expect(readLinkToken('#token=%20%20')).toBeNull();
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

describe('the page of a password link', () => {
  const BAD = "This link no longer works. Ask your clinic's admin for a new one.";
  async function choose() {
    await userEvent.type(screen.getByLabelText('New password'), GOOD_PASSWORD);
    await userEvent.type(screen.getByLabelText('Type it again'), GOOD_PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }));
  }

  it('sends the same request as an invite, empties the address, and revokes the session it gets', async () => {
    const fetchMock = backend({ [ACCEPT]: () => json(200, ISSUED), [LOGOUT]: () => json(200, { message: 'Logged out' }) });
    const view = renderAt('/new-password#token=t-pw', { live: true, locale: 'en' });

    expect(screen.getByRole('heading', { name: 'Choose a new password' })).toBeInTheDocument();
    expect(view.path()).toBe('/new-password');
    expect(view.hash()).toBe('');
    expect(document.body).not.toHaveTextContent(/invit/i);
    await choose();

    expect(await screen.findByRole('heading', { name: 'Your password is changed. Sign in with it now.' })).toBeInTheDocument();
    expect(JSON.parse(String(requestsTo(fetchMock, ACCEPT)[0].body))).toEqual({ token: 't-pw', password: GOOD_PASSWORD });
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(1);
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/staff/login');
  });

  it('says that a used link no longer works', async () => {
    backend({ [ACCEPT]: () => refusal(400, 'INVITE_INVALID') });
    renderAt('/new-password#token=t-used', { live: true, locale: 'en' });
    await choose();
    expect(await screen.findByRole('alert')).toHaveTextContent(BAD);
  });

  it('says so too when part of the link is missing', () => {
    renderAt('/new-password', { live: true, locale: 'en' });
    expect(screen.getByRole('heading', { name: BAD })).toBeInTheDocument();
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/staff/login');
  });

  it('reads right in Arabic', () => {
    renderAt('/new-password#token=t', { live: true, locale: 'ar' });
    expect(screen.getByRole('heading', { name: 'اختار كلمة مرور جديدة' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'غيّر كلمة المرور' })).toBeInTheDocument();
  });

  // Review Focus 5: the link opened on the desk PC, where a colleague is signed in.
  it.each(['/new-password', '/invite', '/reset-password'])('%s ends the session of whoever was signed in here', async (page) => {
    const b64 = (v: unknown) => btoa(JSON.stringify(v)).replace(/=+$/, '');
    localStorage.setItem('carepath.staff.facility', JSON.stringify({ id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: null }));
    let signedOut = false;
    backend({
      '/api/v1/auth/refresh': () =>
        signedOut
          ? refusal(401, 'REFRESH_TOKEN_INVALID')
          : json(200, { access_token: `${b64({})}.${b64({ sub: '7', facility_id: 3, staff_types: ['ADMIN'] })}.s`, expires_in: 900 }),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
      '/api/v1/users/7': () => json(200, { id: 7, facility_id: 3, full_name: 'Mona Adel', email: 'mona@nile.test', active: true }),
      [ACCEPT]: () => json(200, ISSUED),
      // This one ends the colleague's session itself; an invite's needs the sign-out below.
      [RESET]: () => {
        signedOut = true;
        return new Response(null, { status: 204 });
      },
      [LOGOUT]: () => {
        signedOut = true;
        return json(200, { message: 'Logged out' });
      },
    });
    const view = renderAt(`${page}#token=t-pw`, { live: true, locale: 'en' });
    await waitFor(() => expect(staffAuth.hasSession()).toBe(true));
    expect(await screen.findByText(/signed in on this browser/i)).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('New password'), GOOD_PASSWORD);
    await userEvent.type(screen.getByLabelText('Type it again'), GOOD_PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: /Change password|Activate account/ }));
    await screen.findByRole('link', { name: 'Go to sign in' });

    expect(staffAuth.hasSession()).toBe(false);
    await view.go('/staff');
    await waitFor(() => expect(view.path()).toBe('/staff/login'));
    expect(screen.queryByText('Mona Adel')).not.toBeInTheDocument();
  });
});

// A colleague left signed in on the desk PC is told about before the link signs them out, not after.
describe.each([
  ['/new-password', 'Change password'],
  ['/invite', 'Activate account'],
])('%s where a colleague is signed in', (page, submit) => {
  const WARNING = 'Someone is signed in on this browser. Saving will sign them out.';
  const button = () => screen.getByRole('button', { name: submit });

  it('warns before anything is saved, without naming them', async () => {
    const { fetchMock } = openAs(['DOCTOR'], `${page}#token=t`);

    // The status is there from the start, so a screen reader speaks what appears in it.
    const status = screen.getByRole('status');
    await waitFor(() => expect(status).toHaveTextContent(WARNING));
    expect(button()).toBeEnabled();
    expect(document.body).not.toHaveTextContent('Omar');
    expect(requestsTo(fetchMock, ACCEPT)).toHaveLength(0);
  });

  it('cannot be sent until it is known whether someone is signed in', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = openAs(['DOCTOR'], `${page}#token=t`, {
      '/api/v1/auth/refresh': () => new Promise<Response>((resolve) => (answer = resolve)),
    });
    await userEvent.type(screen.getByLabelText('New password'), GOOD_PASSWORD);
    await userEvent.type(screen.getByLabelText('Type it again'), `${GOOD_PASSWORD}{Enter}`);
    expect(button()).toBeDisabled();
    expect(requestsTo(fetchMock, ACCEPT)).toHaveLength(0);

    await act(async () => answer(refusal(401, 'REFRESH_TOKEN_INVALID')));
    await waitFor(() => expect(button()).toBeEnabled());
    expect(screen.queryByText(WARNING)).not.toBeInTheDocument();
  });

  describe('and finding that out is slow', () => {
    const MAYBE = 'If someone is signed in on this browser, saving will sign them out.';
    const never = () => new Promise<Response>(() => undefined);
    const pass = (ms: number) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
    const save = async () => {
      fireEvent.change(screen.getByLabelText('New password'), { target: { value: GOOD_PASSWORD } });
      fireEvent.change(screen.getByLabelText('Type it again'), { target: { value: GOOD_PASSWORD } });
      fireEvent.click(button());
      await pass(0);
    };
    beforeEach(() => void vi.useFakeTimers());
    afterEach(() => void vi.useRealTimers());

    it('says what it waits for, and after five seconds lets them save with a warning', async () => {
      openAs(['DOCTOR'], `${page}#token=t`, { '/api/v1/auth/refresh': never });
      const status = screen.getByRole('status');
      expect(status).toBeEmptyDOMElement();
      await pass(1_000);
      expect(status).toHaveTextContent('Checking if someone is signed in on this browser…');
      expect(button()).toBeDisabled();
      await pass(4_000);
      expect(status).toHaveTextContent(MAYBE);
      expect(button()).toBeEnabled();
    });

    it("does not wait for the clinic's status once it knows", async () => {
      openAs(['DOCTOR'], `${page}#token=t`, { '/api/v1/clinic/status': never });
      await pass(0);
      expect(screen.getByRole('status')).toHaveTextContent(WARNING);
      expect(button()).toBeEnabled();
    });

    it('never brings the colleague back when the answer comes after saving', async () => {
      let answer!: (r: Response) => void;
      let signal: AbortSignal | null | undefined;
      const token = `${btoa('{}')}.${btoa(JSON.stringify({ sub: '7', facility_id: 3, staff_types: ['ADMIN'] }))}.s`;
      const { view } = openAs(['DOCTOR'], `${page}#token=t`, {
        '/api/v1/auth/refresh': (_body, init) => {
          signal = init.signal;
          return new Promise<Response>((resolve) => (answer = resolve));
        },
        [ACCEPT]: () => json(200, ISSUED),
        [LOGOUT]: () => json(200, { message: 'Logged out' }),
      });
      await pass(5_000);
      await save();
      expect(screen.getByRole('link', { name: 'Go to sign in' })).toBeInTheDocument();
      // Given up, so the browser takes no cookie from it either.
      expect(signal?.aborted).toBe(true);

      await act(async () => answer(json(200, { access_token: token, expires_in: 900 })));
      await pass(0);
      expect(staffAuth.hasSession()).toBe(false);
      await view.go('/staff');
      await pass(0);
      expect(view.path()).toBe('/staff/login');
    });

    it("never puts the colleague's name on whoever signs in next", async () => {
      let name!: (r: Response) => void;
      const token = `${btoa('{}')}.${btoa(JSON.stringify({ sub: '9', facility_id: 3, staff_types: ['DOCTOR'] }))}.s`;
      localStorage.setItem('carepath.staff.lastClinic', JSON.stringify({ id: 3, name: 'Nile Family Clinic', address: null }));
      const { view } = openAs(['DOCTOR'], `${page}#token=t`, {
        '/api/v1/users/7': () => new Promise<Response>((resolve) => (name = resolve)),
        [ACCEPT]: () => json(200, ISSUED),
        [LOGOUT]: () => json(200, { message: 'Logged out' }),
        '/api/v1/auth/login': () => json(200, { ...ISSUED, token }),
      });
      await pass(0);
      await save();
      fireEvent.click(screen.getByRole('link', { name: 'Go to sign in' }));
      await pass(0);
      fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'hany@clinic.test' } });
      fireEvent.change(screen.getByLabelText('Password'), { target: { value: GOOD_PASSWORD } });
      fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
      await pass(0);
      expect(view.path()).not.toBe('/staff/login');
      expect(document.body).toHaveTextContent('Dr. Hany');

      await act(async () => name(json(200, { id: 7, facility_id: 3, full_name: 'Dr. Omar Sami', email: 'o@n.test', active: true })));
      await pass(0);
      expect(document.body).toHaveTextContent('Dr. Hany');
      expect(document.body).not.toHaveTextContent('Omar');
    });
  });

  it('says nothing when nobody is', () => {
    renderAt(`${page}#token=t`, { live: true, locale: 'en' });
    expect(button()).toBeEnabled();
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
  });
});

it('warns in Arabic too', async () => {
  openAs(['DOCTOR'], '/new-password#token=t', {}, 'ar');
  expect(await screen.findByText('فيه حد داخل بحسابه على المتصفح ده. لما تحفظ هيخرج من حسابه.')).toBeInTheDocument();
});

it('says the slow words in Arabic too', async () => {
  vi.useFakeTimers();
  try {
    openAs(['DOCTOR'], '/new-password#token=t', { '/api/v1/auth/refresh': () => new Promise<Response>(() => undefined) }, 'ar');
    await act(async () => void (await vi.advanceTimersByTimeAsync(1_000)));
    expect(screen.getByRole('status')).toHaveTextContent('بنشوف لو فيه حد داخل بحسابه على المتصفح ده…');
    await act(async () => void (await vi.advanceTimersByTimeAsync(4_000)));
    expect(screen.getByRole('status')).toHaveTextContent('لو فيه حد داخل بحسابه على المتصفح ده، لما تحفظ هيخرج من حسابه.');
  } finally {
    vi.useRealTimers();
  }
});

describe('the page of a link that came by email', () => {
  const DEAD = 'This link no longer works. Ask for a new one.';
  async function choose() {
    await userEvent.type(screen.getByLabelText('New password'), GOOD_PASSWORD);
    await userEvent.type(screen.getByLabelText('Type it again'), GOOD_PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }));
  }

  it('empties the address, sets the password, and leads to the sign-in', async () => {
    const fetchMock = backend({ [RESET]: () => new Response(null, { status: 204 }) });
    const view = renderAt('/reset-password#token=t-mail', { live: true, locale: 'en' });
    expect(screen.getByRole('heading', { name: 'Choose a new password' })).toBeInTheDocument();
    expect(view.path()).toBe('/reset-password');
    expect(view.hash()).toBe('');
    await choose();

    expect(await screen.findByRole('heading', { name: 'Your password is changed. Sign in with it now.' })).toBeInTheDocument();
    expect(JSON.parse(String(requestsTo(fetchMock, RESET)[0].body))).toEqual({ token: 't-mail', password: GOOD_PASSWORD });
    // The server signs out whoever was here with that same request, so it can't half happen.
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(0);
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/staff/login');
  });

  it.each([
    ['used or expired', () => refusal(400, 'RESET_LINK_INVALID')],
    ['cut short', () => refusal(400, 'VALIDATION_ERROR', { field_errors: { token: 'size must be between 0 and 200' } })],
  ])('says that a link that is %s is dead, and leads to a new one', async (_, answer) => {
    backend({ [RESET]: answer, '/api/v1/auth/options': () => json(200, { password_reset: true }) });
    const view = renderAt('/reset-password#token=t-used', { live: true, locale: 'en' });
    await choose();
    // The form is gone, and the focus with it: it goes to the words that say why.
    await waitFor(() => expect(screen.getByRole('heading', { name: DEAD })).toHaveFocus());
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Forgot your password?' }));
    expect(view.path()).toBe('/staff/forgot-password');
  });

  it('says so too when part of the link is missing', () => {
    renderAt('/reset-password', { live: true, locale: 'en' });
    expect(screen.getByRole('heading', { name: DEAD })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Forgot your password?' })).toHaveAttribute('href', '/staff/forgot-password');
  });

  // Only the part after # changes then, so the browser doesn't load the page anew.
  it.each(['/reset-password', '/new-password', '/invite'])('%s takes a fresh link opened in the tab of a dead one', async (page) => {
    const view = renderAt(page, { live: true, locale: 'en' });
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
    await view.go(`${page}#token=t-fresh`);
    expect(screen.getByLabelText('New password')).toBeInTheDocument();
    expect(view.hash()).toBe('');
  });

  it('sends the fresh link, not the dead one', async () => {
    const sent: unknown[] = [];
    backend({
      [RESET]: (body) => {
        sent.push(body?.token);
        return sent.length === 1 ? refusal(400, 'RESET_LINK_INVALID') : new Response(null, { status: 204 });
      },
      [LOGOUT]: () => json(200, {}),
    });
    const view = renderAt('/reset-password#token=t-used', { live: true, locale: 'en' });
    await choose();
    await screen.findByRole('heading', { name: DEAD });
    await view.go('/reset-password#token=t-fresh');
    expect(screen.getByLabelText('New password')).toHaveValue('');
    await choose();
    await screen.findByRole('heading', { name: 'Your password is changed. Sign in with it now.' });
    expect(sent).toEqual(['t-used', 't-fresh']);
  });

  it('keeps the form when the server is out of reach', async () => {
    backend({ [RESET]: () => Promise.reject(new TypeError('Failed to fetch')) });
    renderAt('/reset-password#token=t', { live: true, locale: 'en' });
    await choose();
    expect(await screen.findByRole('alert')).toHaveTextContent("We couldn't reach the server.");
    expect(screen.getByLabelText('New password')).toHaveValue(GOOD_PASSWORD);
  });

  it("solves the challenge under the backend's staff-reset action", async () => {
    vi.stubEnv('VITE_TURNSTILE_SITE_KEY', '1x00000000000000000000AA');
    const actions: (string | undefined)[] = [];
    window.turnstile = {
      render: vi.fn((_el: HTMLElement, options: TurnstileRenderOptions) => `w${actions.push(options.action)}`),
      reset: vi.fn(),
      remove: vi.fn(),
    };
    renderAt('/reset-password#token=t', { live: true, locale: 'en' });
    await waitFor(() => expect(actions.at(-1)).toBe('staff-reset'));
  });

  it('reads right in Arabic', () => {
    renderAt('/reset-password', { live: true, locale: 'ar' });
    expect(screen.getByRole('heading', { name: 'الرابط ده مبقاش شغال. اطلب رابط جديد.' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'نسيت كلمة المرور؟' })).toBeInTheDocument();
  });
});
