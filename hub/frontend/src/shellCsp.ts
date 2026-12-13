import { TURNSTILE_ORIGIN } from './lib/turnstile';

// Keep in step with SecurityConfig.shellContentSecurityPolicy(boolean) on the backend.

/** The shell CSP; with Turnstile on, its origin joins script-src and a 'self' frame-src. */
export function shellContentSecurityPolicy(turnstile: boolean): string {
  return [
    "default-src 'self'",
    turnstile ? `script-src 'self' ${TURNSTILE_ORIGIN}` : "script-src 'self'",
    "style-src 'self'",
    "style-src-elem 'self'",
    "style-src-attr 'unsafe-inline'",
    "img-src 'self' data:",
    "font-src 'self'",
    "connect-src 'self'",
    ...(turnstile ? [`frame-src 'self' ${TURNSTILE_ORIGIN}`] : []),
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ].join('; ');
}

export const SHELL_CONTENT_SECURITY_POLICY = shellContentSecurityPolicy(false);
