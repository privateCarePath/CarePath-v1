// Cloudflare Turnstile loader (carry A2 "Turnstile vs. the new frontend", part 2).
//
// The widget is on only when the build sets VITE_TURNSTILE_SITE_KEY. Build with it exactly when
// the backend runs with TURNSTILE_ENABLED=true: that switch is what admits TURNSTILE_ORIGIN to the
// shell CSP (SecurityConfig.shellContentSecurityPolicy). Without the key nothing is loaded and no
// token header is sent.
//
// Local dev and tests: Cloudflare's test site key 1x00000000000000000000AA always passes.

export const TURNSTILE_ORIGIN = 'https://challenges.cloudflare.com';

/** Explicit rendering: the script never scans the page, the hook renders each widget itself. */
export const TURNSTILE_SCRIPT_SRC = `${TURNSTILE_ORIGIN}/turnstile/v0/api.js?render=explicit`;

/** Request header the backend's TurnstileFilter (A2) reads the token from. */
export const TURNSTILE_HEADER = 'X-Turnstile-Token';

export interface TurnstileRenderOptions {
  sitekey: string;
  action?: string;
  language?: string;
  size?: 'normal' | 'flexible' | 'compact';
  callback?: (token: string) => void;
  'expired-callback'?: () => void;
  'timeout-callback'?: () => void;
  'error-callback'?: (code: string) => boolean | void;
}

export interface TurnstileApi {
  render(container: HTMLElement, options: TurnstileRenderOptions): string | undefined;
  reset(widgetId?: string): void;
  remove(widgetId?: string): void;
}

declare global {
  interface Window {
    turnstile?: TurnstileApi;
  }
}

/** The site key, read per call so tests can switch it with vi.stubEnv. */
export function turnstileSiteKey(): string | undefined {
  const key = import.meta.env.VITE_TURNSTILE_SITE_KEY;
  return typeof key === 'string' && key.trim() ? key.trim() : undefined;
}

let loading: Promise<TurnstileApi> | null = null;

/**
 * Loads api.js once per page. A failed load is not cached, so the next widget mount tries again.
 * The script is added from code, never written into index.html, so the shell stays 'self'-only
 * whenever Turnstile is off (src/csp.test.ts).
 */
export function loadTurnstile(): Promise<TurnstileApi> {
  if (window.turnstile) return Promise.resolve(window.turnstile);
  if (loading) return loading;
  loading = new Promise<TurnstileApi>((resolve, reject) => {
    const script = document.createElement('script');
    script.src = TURNSTILE_SCRIPT_SRC;
    script.async = true;
    script.onload = () => {
      if (window.turnstile) resolve(window.turnstile);
      else fail();
    };
    script.onerror = fail;
    function fail() {
      loading = null;
      script.remove();
      reject(new Error('turnstile_unavailable'));
    }
    document.head.appendChild(script);
  });
  return loading;
}

/** Test hook: forget a cached load between tests. */
export function resetTurnstileLoaderForTests() {
  loading = null;
}
