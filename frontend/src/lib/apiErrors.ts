import { ApiError } from '../api/http';
import type { MessageKey } from '../i18n/messages';

/** The code of any thrown value: a backend refusal's code, or NETWORK for anything else. */
export function codeOf(err: unknown): string {
  return err instanceof ApiError ? err.code : 'NETWORK';
}

/** The generic line for a refusal no screen handles on its own. Never the backend's message. */
export function genericErrorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  if (code === 'NETWORK') return 'admin.error.network';
  if (code === 'RATE_LIMITED') return 'admin.error.rateLimited';
  // A doctor's licence was withdrawn since the page was opened (LIC-1).
  if (code === 'DOCTOR_NOT_VERIFIED') return 'licence.notNow';
  return 'admin.error.generic';
}

export function fieldErrorsOf(err: unknown): Record<string, string> {
  return err instanceof ApiError ? err.fieldErrors : {};
}
