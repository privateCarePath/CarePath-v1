import { StrictMode } from 'react';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { api, ApiError } from './api';
import { liveApi } from './api/live';
import { mockApi } from './api/mock';
import { useTurnstile } from './components/Turnstile';
import { I18nProvider } from './i18n/I18n';
import {
  loadTurnstile,
  resetTurnstileLoaderForTests,
  TURNSTILE_SCRIPT_SRC,
  type TurnstileApi,
  type TurnstileRenderOptions,
} from './lib/turnstile';
import { renderAt } from './test-utils';
import { shellContentSecurityPolicy } from './shellCsp';

// Cloudflare's documented always-pass test site key.
const TEST_SITE_KEY = '1x00000000000000000000AA';

/** A stand-in for Cloudflare's api.js: records widgets and lets a test solve or fail them. */
function installFakeTurnstile() {
  const widgets = new Map<string, TurnstileRenderOptions>();
  let next = 0;
  const fake = {
    render: vi.fn((_el: HTMLElement, options: TurnstileRenderOptions) => {
      const id = `w${++next}`;
      widgets.set(id, options);
      return id;
    }),
    reset: vi.fn(),
    remove: vi.fn((id?: string) => {
      if (id) widgets.delete(id);
    }),
    live: () => widgets.size,
    solve(token = 'tok-1') {
      act(() => widgets.forEach((o) => o.callback?.(token)));
    },
    error() {
      act(() => widgets.forEach((o) => o['error-callback']?.('110200')));
    },
  };
  window.turnstile = fake satisfies TurnstileApi;
  return fake;
}

const field = (name: RegExp | string) => screen.getByLabelText(name);

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  delete window.turnstile;
  resetTurnstileLoaderForTests();
  document.head.querySelectorAll('script[src*="challenges.cloudflare.com"]').forEach((s) => s.remove());
});

describe('Turnstile off (no VITE_TURNSTILE_SITE_KEY)', () => {
  it('loads no script and renders no widget', async () => {
    renderAt('/login');
    expect(screen.queryByTestId('turnstile')).not.toBeInTheDocument();
    expect(document.querySelector('script[src*="challenges.cloudflare.com"]')).toBeNull();
    expect(screen.getByRole('button', { name: 'دخول' })).toBeEnabled();
  });
});

describe('Turnstile on', () => {
  beforeEach(() => vi.stubEnv('VITE_TURNSTILE_SITE_KEY', TEST_SITE_KEY));

  it('login: blocked until the challenge is solved, then sends the token', async () => {
    const ts = installFakeTurnstile();
    const login = vi.spyOn(api, 'login').mockResolvedValue({ pre_auth_token: 'p', next: 'done' });
    const user = userEvent.setup();
    const { path } = renderAt('/login');

    await waitFor(() => expect(ts.render).toHaveBeenCalledTimes(1));
    expect(ts.render.mock.calls[0][1]).toMatchObject({ sitekey: TEST_SITE_KEY, action: 'login', language: 'ar' });
    expect(screen.getByRole('button', { name: 'دخول' })).toBeDisabled();

    ts.solve('tok-login');
    await user.type(field('بيانات الدخول'), 'm.hassan');
    await user.type(field('كلمة المرور'), 'demo1234');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(login).toHaveBeenCalledWith('m.hassan', 'demo1234', 'tok-login');
    await waitFor(() => expect(path()).toBe('/app'));
  });

  it('login: a failed attempt resets the widget, and the next attempt waits for a fresh token', async () => {
    const ts = installFakeTurnstile();
    const login = vi.spyOn(api, 'login').mockRejectedValue(new ApiError(401, 'invalid_credentials'));
    const user = userEvent.setup();
    renderAt('/login');
    await waitFor(() => expect(ts.render).toHaveBeenCalled());

    ts.solve('tok-1');
    await user.type(field('بيانات الدخول'), 'm.hassan');
    await user.type(field('كلمة المرور'), 'wrong');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('بيانات الدخول أو كلمة المرور غير صحيحة');
    expect(ts.reset).toHaveBeenCalledWith('w1');
    expect(screen.getByRole('button', { name: 'دخول' })).toBeDisabled();

    ts.solve('tok-2');
    await user.type(field('كلمة المرور'), 'wrong-again');
    await user.click(screen.getByRole('button', { name: 'دخول' }));
    expect(login).toHaveBeenLastCalledWith('m.hassan', 'wrong-again', 'tok-2');
  });

  it('an expired token disables the form again', async () => {
    const ts = installFakeTurnstile();
    renderAt('/login');
    await waitFor(() => expect(ts.render).toHaveBeenCalled());
    ts.solve();
    expect(screen.getByRole('button', { name: 'دخول' })).toBeEnabled();

    act(() => ts.render.mock.calls[0][1]['expired-callback']?.());
    expect(screen.getByRole('button', { name: 'دخول' })).toBeDisabled();
  });

  it('a challenge error shows a message instead of waiting forever', async () => {
    const ts = installFakeTurnstile();
    renderAt('/login');
    await waitFor(() => expect(ts.render).toHaveBeenCalled());

    ts.error();
    expect(screen.getByRole('alert')).toHaveTextContent('معرفناش نتأكد إن المتصفح سليم');
    expect(screen.getByRole('button', { name: 'دخول' })).toBeDisabled();
  });

  it('a script that fails to load shows the same message', async () => {
    renderAt('/login');
    const script = await waitFor(() => {
      const s = document.head.querySelector<HTMLScriptElement>('script[src*="challenges.cloudflare.com"]');
      expect(s).not.toBeNull();
      return s!;
    });
    act(() => script.dispatchEvent(new Event('error')));

    expect(await screen.findByRole('alert')).toHaveTextContent('معرفناش نتأكد إن المتصفح سليم');
    expect(document.head.querySelector('script[src*="challenges.cloudflare.com"]')).toBeNull();
  });

  it('recovery request sends the token', async () => {
    const ts = installFakeTurnstile();
    const request = vi.spyOn(api, 'recoveryRequest').mockResolvedValue({ reset_id: 'r1', resend_after: 60 });
    const user = userEvent.setup();
    renderAt('/recover');
    await waitFor(() => expect(ts.render).toHaveBeenCalled());
    expect(ts.render.mock.calls[0][1].action).toBe('recovery');

    ts.solve('tok-rec');
    await user.type(field('الموبايل أو الإيميل أو الكود'), '01012345678');
    await user.click(screen.getByRole('button', { name: 'ابعت الرمز' }));
    expect(request).toHaveBeenCalledWith('01012345678', 'tok-rec');
  });

  it('recovery resend needs its own token', async () => {
    const ts = installFakeTurnstile();
    const request = vi.spyOn(api, 'recoveryRequest').mockResolvedValue({ reset_id: 'r2', resend_after: 60 });
    const user = userEvent.setup();
    renderAt('/recover/code', { flow: { resetId: 'r1', resetIdentifier: '01012345678' } });
    await waitFor(() => expect(ts.render).toHaveBeenCalled());

    const resend = screen.getByRole('button', { name: 'ابعت رمز جديد' });
    expect(resend).toBeDisabled();
    ts.solve('tok-resend');
    await user.click(resend);
    expect(request).toHaveBeenCalledWith('01012345678', 'tok-resend');
    expect(ts.reset).toHaveBeenCalled();
  });

  it('signup review sends the token with the details', async () => {
    const ts = installFakeTurnstile();
    const start = vi
      .spyOn(api, 'signupStart')
      .mockResolvedValue({ signup_id: 's1', otp: { expires_in: 600, resend_after: 60 } });
    const user = userEvent.setup();
    renderAt('/signup');

    await user.type(field('الرقم القومي'), '29803150123456');
    await user.type(field('رقم الموبايل'), '01012345678');
    await user.type(field('كلمة مرور جديدة'), 'goodpass1');
    await user.click(screen.getByRole('button', { name: 'التالي' }));

    await waitFor(() => expect(ts.render).toHaveBeenCalled());
    expect(ts.render.mock.calls[0][1].action).toBe('signup');
    expect(screen.getByRole('button', { name: 'صح، ابعت الرمز' })).toBeDisabled();
    ts.solve('tok-sgn');
    await user.click(screen.getByRole('button', { name: 'صح، ابعت الرمز' }));
    expect(start).toHaveBeenCalledWith(
      { national_id: '29803150123456', phone: '01012345678', password: 'goodpass1' },
      'tok-sgn',
    );
  });

  it('StrictMode leaves exactly one widget, and unmount removes it', async () => {
    const ts = installFakeTurnstile();
    function Harness() {
      return <>{useTurnstile('login').widget}</>;
    }
    const { unmount } = render(
      <StrictMode>
        <I18nProvider initialLocale="ar">
          <Harness />
        </I18nProvider>
      </StrictMode>,
    );
    await waitFor(() => expect(ts.render).toHaveBeenCalled());
    await waitFor(() => expect(ts.live()).toBe(1));

    unmount();
    expect(ts.live()).toBe(0);
  });

  it('the mock rejects a protected call without a token, like the backend will', async () => {
    await expect(mockApi.login('m.hassan', 'demo1234', undefined)).rejects.toMatchObject({ code: 'forbidden' });
    await expect(mockApi.recoveryRequest('m.hassan', undefined)).rejects.toMatchObject({ code: 'forbidden' });
  });
});

describe('loadTurnstile', () => {
  it('adds one explicit-render script for concurrent callers', async () => {
    const a = loadTurnstile();
    const b = loadTurnstile();
    const scripts = document.head.querySelectorAll<HTMLScriptElement>('script[src*="challenges.cloudflare.com"]');
    expect(scripts).toHaveLength(1);
    expect(scripts[0].src).toBe(TURNSTILE_SCRIPT_SRC);
    expect(TURNSTILE_SCRIPT_SRC).toContain('render=explicit');

    const ts = installFakeTurnstile();
    scripts[0].dispatchEvent(new Event('load'));
    await expect(a).resolves.toBe(ts);
    await expect(b).resolves.toBe(ts);
  });
});

describe('live client', () => {
  function stubFetch() {
    return vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ pre_auth_token: 'p', next: 'done' }), { status: 200 }),
    );
  }
  const headersOf = (f: ReturnType<typeof stubFetch>) => f.mock.calls[0][1]?.headers as Record<string, string>;

  it('sends X-Turnstile-Token when it has a token', async () => {
    const f = stubFetch();
    await liveApi.login('m.hassan', 'pw', 'tok-live');
    expect(headersOf(f)['X-Turnstile-Token']).toBe('tok-live');
  });

  it('sends no Turnstile header without one', async () => {
    const f = stubFetch();
    await liveApi.login('m.hassan', 'pw', undefined);
    expect(headersOf(f)).not.toHaveProperty('X-Turnstile-Token');
  });
});

describe('shell CSP (vite preview)', () => {
  // The same literals are asserted in ShellCspTurnstileTest on the backend: change both together.
  it('off is self-only', () => {
    expect(shellContentSecurityPolicy(false)).toBe(
      "default-src 'self'; script-src 'self'; style-src 'self'; style-src-elem 'self'; " +
        "style-src-attr 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; " +
        "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'",
    );
  });

  it('on admits challenges.cloudflare.com to script-src and frame-src only', () => {
    expect(shellContentSecurityPolicy(true)).toBe(
      "default-src 'self'; script-src 'self' https://challenges.cloudflare.com; style-src 'self'; " +
        "style-src-elem 'self'; style-src-attr 'unsafe-inline'; img-src 'self' data:; font-src 'self'; " +
        "connect-src 'self'; frame-src 'self' https://challenges.cloudflare.com; object-src 'none'; " +
        "base-uri 'self'; form-action 'self'; frame-ancestors 'none'",
    );
  });
});
