import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { useI18n } from '../i18n/I18n';
import { loadTurnstile, turnstileSiteKey } from '../lib/turnstile';

/**
 * The widget's action. The backend refuses a token solved under another action
 * (SiteverifyTurnstileVerifier), so the staff forms use the A2 backend's names:
 * `staff-login`, `accept-invite`, `staff-forgot` and `staff-reset` (TurnstileFilter.ACTIONS).
 */
export type TurnstileAction = 'login' | 'recovery' | 'signup' | 'staff-login' | 'accept-invite' | 'platform-login'
  | 'staff-forgot'
  | 'staff-reset'
  | 'portal-login'
  | 'portal-setup'
  | 'portal-link';

export interface TurnstileState {
  /** False when the build has no site key: no widget, no token, nothing gates the form. */
  enabled: boolean;
  /** The current token, or undefined when Turnstile is off or no challenge is solved yet. */
  token: string | undefined;
  /** True when a protected request may be sent now. */
  ready: boolean;
  /** The script or the challenge failed; the form shows an error instead of waiting forever. */
  failed: boolean;
  /**
   * Call after every request that used the token, failed or not: a token is single-use
   * (and valid for 5 minutes), so the next submit needs a fresh one.
   */
  reset: () => void;
  /** The element to place in the form. Null when Turnstile is off. */
  widget: ReactNode;
}

/**
 * One explicitly rendered Turnstile widget for a form. It renders once per container element in
 * an effect and is removed when that element goes away (unmount, or a screen swapping views), so
 * React StrictMode's mount → unmount → mount leaves exactly one widget behind.
 */
export function useTurnstile(action: TurnstileAction): TurnstileState {
  const { locale } = useI18n();
  const sitekey = turnstileSiteKey();
  const enabled = sitekey !== undefined;
  // A callback ref held in state: a new container element (the form re-mounted) re-runs the effect.
  const [container, setContainer] = useState<HTMLDivElement | null>(null);
  const widgetId = useRef<string | undefined>(undefined);
  const [token, setToken] = useState<string | undefined>(undefined);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (!sitekey || !container) return;
    let cancelled = false;
    setFailed(false);
    loadTurnstile()
      .then((turnstile) => {
        if (cancelled) return;
        widgetId.current = turnstile.render(container, {
          sitekey,
          action,
          language: locale,
          size: 'flexible',
          callback: (value) => {
            setToken(value);
            setFailed(false);
          },
          'expired-callback': () => setToken(undefined),
          'timeout-callback': () => setToken(undefined),
          'error-callback': () => {
            setToken(undefined);
            setFailed(true);
            return true; // handled here; Turnstile does not rethrow it to the console
          },
        });
      })
      .catch(() => {
        if (!cancelled) setFailed(true);
      });
    return () => {
      cancelled = true;
      if (widgetId.current !== undefined) window.turnstile?.remove(widgetId.current);
      widgetId.current = undefined;
      setToken(undefined);
    };
  }, [sitekey, container, action, locale]);

  const reset = useCallback(() => {
    setToken(undefined);
    if (widgetId.current !== undefined) window.turnstile?.reset(widgetId.current);
  }, []);

  return {
    enabled,
    token: enabled ? token : undefined,
    ready: !enabled || token !== undefined,
    failed: enabled && failed,
    reset,
    widget: enabled ? <div ref={setContainer} className="auth-turnstile" data-testid="turnstile" /> : null,
  };
}
