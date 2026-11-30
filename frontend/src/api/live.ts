import {
  ApiError,
  type ApiErrorCode,
  type AuthApi,
  type FieldError,
} from './types';
import { TURNSTILE_HEADER } from '../lib/turnstile';

const BASE = '/api/v1';
const TIMEOUT_MS = 30_000; // L1e: slow networks can take up to 30 s; past that it is a network error.

const KNOWN_CODES: ReadonlySet<string> = new Set<ApiErrorCode>([
  'invalid_credentials',
  'locked',
  'code_invalid',
  'reset_token_invalid',
  'otp_invalid',
  'otp_expired',
]);

function currentLocale(): string {
  return document.documentElement.lang || 'ar';
}

async function request<T>(
  method: 'GET' | 'POST',
  path: string,
  options: { body?: unknown; token?: string; turnstileToken?: string } = {},
): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  let res: Response;
  try {
    res = await fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      signal: controller.signal,
      headers: {
        Accept: 'application/json',
        'Accept-Language': currentLocale(),
        ...(options.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(options.token ? { Authorization: `Bearer ${options.token}` } : {}),
        ...(options.turnstileToken ? { [TURNSTILE_HEADER]: options.turnstileToken } : {}),
      },
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'network');
  } finally {
    clearTimeout(timer);
  }

  if (res.status === 204) return undefined as T;
  const data: Record<string, unknown> = await res.json().catch(() => ({}));
  if (res.ok) return data as T;

  const raw = typeof data.error === 'string' ? data.error : '';
  const retryAfter = typeof data.retry_after === 'number' ? data.retry_after : undefined;
  if (res.status === 422) {
    throw new ApiError(422, 'validation', undefined, (data.errors as FieldError[]) ?? []);
  }
  if (res.status === 429) throw new ApiError(429, 'locked', retryAfter);
  if (KNOWN_CODES.has(raw)) throw new ApiError(res.status, raw as ApiErrorCode, retryAfter);
  if (res.status === 403) throw new ApiError(403, 'forbidden');
  throw new ApiError(res.status, 'server');
}

export const liveApi: AuthApi = {
  login: (identifier, password, turnstileToken) =>
    request('POST', '/auth/login', { body: { identifier, password }, turnstileToken }),
  facilities: async (token) =>
    (await request<{ facilities: Awaited<ReturnType<AuthApi['facilities']>> }>('GET', '/auth/facilities', { token }))
      .facilities,
  selectFacility: (token, facility_id) => request('POST', '/auth/facility', { token, body: { facility_id } }),

  recoveryRequest: (identifier, turnstileToken) =>
    request('POST', '/auth/recovery/request', { body: { identifier }, turnstileToken }),
  recoveryVerify: (reset_id, code) => request('POST', '/auth/recovery/verify', { body: { reset_id, code } }),
  recoveryComplete: (reset_token, new_password) =>
    request('POST', '/auth/recovery/complete', { body: { reset_token, new_password } }),

  signupStart: (body, turnstileToken) => request('POST', '/signup/start', { body, turnstileToken }),
  signupVerify: (signup_id, code) => request('POST', '/signup/verify', { body: { signup_id, code } }),
  platformConsent: () => request('GET', '/consent/platform/current'),
  recordConsent: (body) => request('POST', '/consent/platform', { body }),
  signupComplete: (signup_token) => request('POST', '/signup/complete', { body: { signup_token } }),
  ackUserCode: (signup_token) => request('POST', '/signup/user-code/ack', { body: { signup_token } }),
};
