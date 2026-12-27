import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import { backend as answers, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const SETUP = '/api/v1/portal/auth/setup';
const LINK = '/api/v1/portal/auth/link';
const LOGIN = '/api/v1/portal/auth/login';
const REFRESH = '/api/v1/portal/auth/refresh';
const LOGOUT = '/api/v1/portal/auth/logout';
const ME = '/api/v1/portal/me';
const PASSWORD = 'Patient-Pass-42';
/** The home also asks for the visits; these tests are about the session, so there are none. */
const backend = (handlers: Record<string, Handler>) => answers({ '/api/v1/portal/visits': () => json(200, []), '/api/v1/portal/allergies': () => json(200, []), ...handlers });

const PROFILE = {
  full_name: 'منى علي',
  email: 'mona@x.test',
  identity_verified: true,
  identity_verified_at: '2026-12-20T09:00:00Z',
  identity_verified_clinic: 'عيادة النيل',
  clinics: [
    { id: 4, name: 'Alexandria Clinic' },
    { id: 3, name: 'عيادة النيل' },
  ],
};
const ISSUED = () => json(200, { token: 'pt-1', expires_in: 900 });
const refusal = (status: number, code: string, extra: Record<string, unknown> = {}) =>
  json(status, { status, error: 'x', message: 'x', code, ...extra });
const NO_SESSION = { [REFRESH]: () => refusal(401, 'INVALID_REFRESH_TOKEN') };

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

const MISSING = "This page opens only from the clinic's link. Open that link again. If you already used it, sign in.";
const chooseSetup = () => userEvent.click(screen.getByRole('button', { name: "No, or can't sign in" }));

async function fillSetup(email: string, password: string, again = password) {
  await userEvent.type(screen.getByLabelText('Email'), email);
  await userEvent.type(screen.getByLabelText('New password'), password);
  await userEvent.type(screen.getByLabelText('Type it again'), again);
  await userEvent.click(screen.getByRole('button', { name: 'Set up my account' }));
}

describe('portal setup', () => {
  it('reads the token from the fragment, clears the address bar, and lands on the home signed in', async () => {
    const fetchMock = backend({ [SETUP]: ISSUED, [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal/setup#token=one-time', { live: true, locale: 'en' });
    await chooseSetup();
    expect(screen.getByRole('heading', { name: 'Set up your CarePath account' })).toBeInTheDocument();
    expect(view.hash()).toBe('');
    expect(view.path()).toBe('/portal/setup');

    await fillSetup('mona@x.test', PASSWORD);
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(await screen.findByText('Alexandria Clinic')).toBeInTheDocument();
    expect(requestsTo(fetchMock, SETUP).map((r) => JSON.parse(r.body as string))).toEqual([
      { token: 'one-time', email: 'mona@x.test', password: PASSWORD },
    ]);
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('one-time');
  });

  it('checks the form before sending anything', async () => {
    const fetchMock = backend({});
    renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSetup();
    await fillSetup('mona@x.test', PASSWORD, 'Patient-Pass-43');
    expect(screen.getByText("The two passwords don't match.")).toBeInTheDocument();

    await userEvent.clear(screen.getByLabelText('Email'));
    await userEvent.type(screen.getByLabelText('Email'), 'mona');
    await userEvent.click(screen.getByRole('button', { name: 'Set up my account' }));
    expect(screen.getByText('Enter a full email address, like name@example.com.')).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('a link that no longer works says to ask the clinic, and drops the form', async () => {
    backend({ [SETUP]: () => refusal(400, 'PORTAL_SETUP_INVALID') });
    renderAt('/portal/setup#token=used', { live: true, locale: 'en' });
    await chooseSetup();
    await fillSetup('mona@x.test', PASSWORD);
    expect(await screen.findByText('This link no longer works. If you already used it, sign in. If not, ask your clinic for a new one.')).toBeInTheDocument();
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/portal/login');
  });

  it('a page opened without its link asks for the link again, and does not call it dead', () => {
    renderAt('/portal/setup', { live: true, locale: 'en' });
    expect(screen.getByText(MISSING)).toBeInTheDocument();
    expect(screen.queryByText(/no longer works/)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to sign in' })).toHaveAttribute('href', '/portal/login');
  });

  it('a taken email shows its message and keeps the form for another try', async () => {
    let tries = 0;
    backend({ [SETUP]: () => (++tries === 1 ? refusal(409, 'PORTAL_EMAIL_TAKEN') : ISSUED()), [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSetup();
    await fillSetup('taken@x.test', PASSWORD);
    expect(await screen.findByText('Another account already uses this email. Use a different one.')).toBeInTheDocument();

    const email = screen.getByLabelText('Email');
    expect(email).toHaveValue('taken@x.test');
    expect(screen.getByLabelText('New password')).toHaveValue(PASSWORD);
    await userEvent.clear(email);
    await userEvent.type(email, 'mona@x.test');
    await userEvent.click(screen.getByRole('button', { name: 'Set up my account' }));
    await waitFor(() => expect(view.path()).toBe('/portal'));
  });

  it('replaces the session of whoever used this browser before', async () => {
    let who = 'Huda Said';
    backend({
      [LOGIN]: ISSUED,
      [REFRESH]: () => refusal(401, 'INVALID_REFRESH_TOKEN'),
      [ME]: () => json(200, { ...PROFILE, full_name: who }),
      [SETUP]: () => {
        who = 'Mona Ali';
        return json(200, { token: 'pt-2', expires_in: 900 });
      },
    });
    await portalApi.login('huda@x.test', PASSWORD);
    renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSetup();
    await fillSetup('mona@x.test', PASSWORD);
    expect(await screen.findByRole('heading', { name: /Mona Ali/ })).toBeInTheDocument();
    expect(screen.queryByText(/Huda Said/)).not.toBeInTheDocument();
  });
});

describe('adding a clinic from its link', () => {
  const fill = async (email: string, password: string) => {
    await userEvent.type(screen.getByLabelText('Email'), email);
    await userEvent.type(screen.getByLabelText('Password'), password);
    await userEvent.click(screen.getByRole('button', { name: 'Sign in and add the clinic' }));
  };
  const chooseSignIn = () => userEvent.click(screen.getByRole('button', { name: 'Yes, sign in' }));

  it('asks first, then signs in to the account the patient already has', async () => {
    const fetchMock = backend({ [LINK]: ISSUED, [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal/setup#token=one-time', { live: true, locale: 'en' });
    expect(view.hash()).toBe('');
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
    // Whoever holds the phone may have an account of their own, so the page says whose link this is.
    expect(screen.getByText(/for the patient whose card the clinic checked\. Does that patient already have/)).toBeInTheDocument();
    await chooseSignIn();
    expect(screen.getByRole('heading', { name: 'Sign in to add this clinic' })).toHaveFocus();
    expect(screen.getByText(/Use the email and password of the patient this link is for\. Their other clinics stay connected/)).toBeInTheDocument();

    await fill('mona@x.test', 'short');
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(await screen.findByText('Alexandria Clinic')).toBeInTheDocument();
    expect(requestsTo(fetchMock, LINK).map((r) => JSON.parse(r.body as string))).toEqual([
      { token: 'one-time', email: 'mona@x.test', password: 'short' },
    ]);
    expect(requestsTo(fetchMock, SETUP)).toHaveLength(0);
  });

  it('a wrong password keeps the link, and the patient can set a new one instead', async () => {
    const fetchMock = backend({
      [LINK]: () => refusal(401, 'INVALID_CREDENTIALS'),
      [SETUP]: ISSUED,
      [ME]: () => json(200, PROFILE),
    });
    const view = renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSignIn();
    await fill('mona@x.test', 'nope');
    expect(await screen.findByRole('alert')).toHaveTextContent(
      "The email or password is incorrect. If you're helping someone else, use their account, not yours.",
    );
    expect(screen.getByLabelText('Password')).toHaveValue('');
    expect(screen.getByLabelText('Email')).toHaveValue('mona@x.test');

    await userEvent.click(screen.getByRole('button', { name: "I can't sign in" }));
    expect(screen.getByRole('heading', { name: 'Set up your CarePath account' })).toHaveFocus();
    expect(screen.getByText(/disconnects their other clinics until each one gives them a new link/)).toBeInTheDocument();
    await fillSetup('mona@x.test', PASSWORD);
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(requestsTo(fetchMock, SETUP).map((r) => JSON.parse(r.body as string).token)).toEqual(['t']);
  });

  it('a patient who chose setup by mistake can go back to signing in', async () => {
    backend({});
    renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSetup();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in to an existing account' }));
    expect(screen.getByRole('heading', { name: 'Sign in to add this clinic' })).toBeInTheDocument();
  });

  it('a link that no longer works says to ask the clinic', async () => {
    backend({ [LINK]: () => refusal(400, 'PORTAL_SETUP_INVALID') });
    renderAt('/portal/setup#token=used', { live: true, locale: 'en' });
    await chooseSignIn();
    await fill('mona@x.test', PASSWORD);
    expect(await screen.findByText('This link no longer works. If you already used it, sign in. If not, ask your clinic for a new one.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: "This link can't be used" })).toHaveFocus();
    expect(screen.queryByLabelText('Password')).not.toBeInTheDocument();
  });

  it('Back from a form returns to the question, with the link still usable', async () => {
    const fetchMock = backend({ [LINK]: ISSUED, [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal/setup#token=one-time', { live: true, locale: 'en' });
    await chooseSetup();
    await userEvent.click(screen.getByRole('button', { name: 'Sign in to an existing account' }));
    await view.go(-1);
    await chooseSignIn();
    await fill('mona@x.test', PASSWORD);
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(requestsTo(fetchMock, LINK).map((r) => JSON.parse(r.body as string).token)).toEqual(['one-time']);
  });

  it('opens a new link in a tab that shows an old one, and clears the address bar again', async () => {
    const fetchMock = backend({
      [LINK]: (body) =>
        (body as { token: string }).token === 'old' ? refusal(400, 'PORTAL_SETUP_INVALID') : ISSUED(),
      [ME]: () => json(200, PROFILE),
    });
    const view = renderAt('/portal/setup#token=old', { live: true, locale: 'en' });
    await chooseSignIn();
    await fill('mona@x.test', PASSWORD);
    await screen.findByText(/no longer works/);

    await view.go('/portal/setup#token=new');
    expect(view.hash()).toBe('');
    await chooseSignIn();
    await fill('mona@x.test', PASSWORD);
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(requestsTo(fetchMock, LINK).map((r) => JSON.parse(r.body as string).token)).toEqual(['old', 'new']);
  });

  it('says to wait after too many attempts', async () => {
    backend({ [LINK]: () => refusal(423, 'ACCOUNT_LOCKED') });
    renderAt('/portal/setup#token=t', { live: true, locale: 'en' });
    await chooseSignIn();
    await fill('mona@x.test', PASSWORD);
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts. Wait a few minutes and try again.');
  });
});

describe('portal sign-in', () => {
  it('opens the portal', async () => {
    const fetchMock = backend({ ...NO_SESSION, [LOGIN]: ISSUED, [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal/login', { live: true, locale: 'en' });
    await userEvent.type(await screen.findByLabelText('Email'), 'mona@x.test');
    await userEvent.type(screen.getByLabelText('Password'), PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(view.path()).toBe('/portal'));
    expect(requestsTo(fetchMock, LOGIN).map((r) => JSON.parse(r.body as string))).toEqual([
      { email: 'mona@x.test', password: PASSWORD },
    ]);
  });

  it('shows one message for a refused sign-in, and how to replace a forgotten password', async () => {
    backend({ ...NO_SESSION, [LOGIN]: () => refusal(401, 'INVALID_CREDENTIALS') });
    renderAt('/portal/login', { live: true, locale: 'en' });
    await userEvent.type(await screen.findByLabelText('Email'), 'mona@x.test');
    await userEvent.type(screen.getByLabelText('Password'), 'wrong');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect. Check them and try again.');
    expect(screen.getByLabelText('Password')).toHaveValue('');
    expect(screen.getByText('Forgot your password? Ask your clinic for a new setup link, and bring your ID card.')).toBeInTheDocument();
  });

  it('says to wait after too many attempts', async () => {
    backend({ ...NO_SESSION, [LOGIN]: () => refusal(429, 'ACCOUNT_LOCKED') });
    renderAt('/portal/login', { live: true, locale: 'en' });
    await userEvent.type(await screen.findByLabelText('Email'), 'mona@x.test');
    await userEvent.type(screen.getByLabelText('Password'), 'wrong');
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Too many attempts. Wait a few minutes and try again.');
  });
});

describe('portal home', () => {
  it('a reload with a valid cookie stays, and shows the identity line and the clinics', async () => {
    backend({ [REFRESH]: ISSUED, [ME]: () => json(200, PROFILE) });
    const view = renderAt('/portal', { live: true, locale: 'en' });
    expect(await screen.findByRole('heading', { name: 'Welcome, منى علي' })).toBeInTheDocument();
    expect(view.path()).toBe('/portal');
    expect(document.querySelector('.portal-identity')).toHaveTextContent(
      'Your identity was verified on 20 December 2026 at عيادة النيل.',
    );
    expect(screen.getAllByRole('listitem').map((li) => li.textContent)).toEqual(['Alexandria Clinic', 'عيادة النيل']);
    expect(screen.getByText('No visits to show yet.')).toBeInTheDocument();
  });

  it('without a session it opens the sign-in', async () => {
    backend(NO_SESSION);
    const view = renderAt('/portal', { live: true, locale: 'en' });
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
  });

  it('signing out ends the session and returns to the sign-in', async () => {
    const fetchMock = backend({ [REFRESH]: ISSUED, [ME]: () => json(200, PROFILE), [LOGOUT]: () => json(200, { status: 'ok' }) });
    const view = renderAt('/portal', { live: true, locale: 'en' });
    await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }));
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(1);
    expect(screen.queryByText(/منى علي/)).not.toBeInTheDocument();
  });

  // The cookie outlives a failed sign-out, so on a shared phone the next visitor must not walk in.
  it('a sign-out the server never got says so, and a reload does not sign back in', async () => {
    let down = true;
    const fetchMock = backend({
      [REFRESH]: ISSUED,
      [ME]: () => json(200, PROFILE),
      [LOGOUT]: () => (down ? refusal(503, 'UNAVAILABLE') : json(200, { status: 'ok' })),
    });
    const view = renderAt('/portal', { live: true, locale: 'en' });
    await userEvent.click(await screen.findByRole('button', { name: 'Sign out' }));
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
    expect(await screen.findByRole('alert')).toHaveTextContent("Sign-out didn't finish.");
    view.unmount();

    const again = renderAt('/portal', { live: true, locale: 'en' });
    await waitFor(() => expect(again.path()).toBe('/portal/login'));
    expect(await screen.findByRole('alert')).toHaveTextContent("Sign-out didn't finish.");
    expect(requestsTo(fetchMock, REFRESH)).toHaveLength(1);

    down = false;
    await userEvent.click(screen.getByRole('button', { name: 'Sign out again' }));
    expect(await screen.findByLabelText('Email')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(3);
  });

  it('signing in after an unfinished sign-out starts clean', async () => {
    localStorage.setItem('carepath.portal.signingOut', '1');
    backend({
      [LOGOUT]: () => refusal(503, 'UNAVAILABLE'),
      [LOGIN]: ISSUED,
      [REFRESH]: ISSUED,
      [ME]: () => json(200, PROFILE),
    });
    const view = renderAt('/portal/login', { live: true, locale: 'en' });
    await userEvent.type(await screen.findByLabelText('Email'), 'mona@x.test');
    await userEvent.type(screen.getByLabelText('Password'), PASSWORD);
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(view.path()).toBe('/portal'));
    view.unmount();
    portalApi.signOut();
    const reload = renderAt('/portal', { live: true, locale: 'en' });
    expect(await screen.findByText('Alexandria Clinic')).toBeInTheDocument();
    expect(reload.path()).toBe('/portal');
  });

  it('a refresh that fails for a moment offers a retry and keeps the session', async () => {
    let refreshes = 0;
    const fetchMock = backend({
      [REFRESH]: () => (++refreshes === 2 ? refusal(503, 'UNAVAILABLE') : ISSUED()),
      [ME]: () => (refreshes < 3 ? refusal(401, 'UNAUTHENTICATED') : json(200, PROFILE)),
    });
    const view = renderAt('/portal', { live: true, locale: 'en' });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Alexandria Clinic')).toBeInTheDocument();
    expect(view.path()).toBe('/portal');
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(0);
  });

  it('says the identity is verified without naming a clinic that is not linked', async () => {
    backend({
      [REFRESH]: ISSUED,
      [ME]: () => json(200, { ...PROFILE, full_name: null, identity_verified_at: null, identity_verified_clinic: null, clinics: [] }),
    });
    renderAt('/portal', { live: true, locale: 'en' });
    expect(await screen.findByText('Your identity has been verified.')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Welcome' })).toBeInTheDocument();
  });

  it('a session ended elsewhere returns to the sign-in', async () => {
    let refreshed = 0;
    backend({
      [REFRESH]: () => (++refreshed === 1 ? ISSUED() : refusal(401, 'INVALID_REFRESH_TOKEN')),
      [ME]: () => refusal(401, 'UNAUTHENTICATED'),
      [LOGOUT]: () => json(200, { status: 'ok' }),
    });
    const view = renderAt('/portal', { live: true, locale: 'en' });
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
  });

  it('explains when no clinic is linked, and offers a retry when loading fails', async () => {
    let calls = 0;
    backend({
      [REFRESH]: ISSUED,
      [ME]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, { ...PROFILE, clinics: [] })),
    });
    renderAt('/portal', { live: true, locale: 'en' });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('No clinic is linked to your account now. Ask your clinic for a link.')).toBeInTheDocument();
  });
});

describe('the portal in Arabic', () => {
  it('reads in Arabic on every page', async () => {
    backend({ [REFRESH]: ISSUED, [ME]: () => json(200, PROFILE) });
    const home = renderAt('/portal', { live: true });
    expect(await screen.findByText('لسه مفيش زيارات تتعرض.')).toBeInTheDocument();
    expect(document.querySelector('.portal-identity')).toHaveTextContent('هويتك اتأكدت يوم 20 ديسمبر 2026 في عيادة النيل.');
    home.unmount();
    portalApi.signOut();
    vi.restoreAllMocks();

    backend(NO_SESSION);
    const login = renderAt('/portal/login', { live: true });
    expect(await screen.findByRole('heading', { name: 'دخول المرضى' })).toBeInTheDocument();
    login.unmount();

    renderAt('/portal/setup#token=t', { live: true });
    await userEvent.click(screen.getByRole('button', { name: 'أيوه، عنده حساب' }));
    expect(screen.getByRole('heading', { name: 'ادخل عشان تضيف العيادة دي' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'مش عارف أدخل' }));
    expect(screen.getByRole('heading', { name: 'جهّز حسابك على CarePath' })).toBeInTheDocument();
  });
});
