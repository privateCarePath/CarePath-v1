// Staff sign-in against the backend as it is today (A2): ported from the legacy frontend's
// api/http.ts and api/auth.ts (roadmap A9). The Track B client in ./live.ts targets the proposed
// identifier login (B1) and signup (B3), which the backend does not serve yet; this module is
// what a live build can actually sign in with until B1 replaces POST /auth/login.
//
// Where the tokens live: the ACCESS token is held in memory only, never in localStorage or a
// readable cookie. It lasts 15 minutes (`expires_in`), so a reload costs one refresh, not a
// sign-in. The REFRESH token is an HttpOnly, SameSite=Strict cookie the backend sets on
// /api/v1/auth; nothing here can read it, and nothing should try to. Requests are same-origin,
// so the browser attaches it to /auth/refresh and /auth/logout by itself.

import { TURNSTILE_HEADER } from '../lib/turnstile';

const BASE = '/api/v1';
const TIMEOUT_MS = 30_000;

/** A public facility search hit: the four fields the backend exposes and nothing else. */
export interface FacilitySearchResult {
  id: number;
  name: string;
  type: string;
  address: string | null;
}

/** The staff credential in a sign-in response. It carries no role (roadmap D12). */
export interface StaffUser {
  id: number;
  facility_id: number;
  full_name: string;
  email: string;
  specialty?: string | null;
  department_id?: number | null;
  active: boolean;
}

export interface StaffAuthResponse {
  token: string;
  expires_in: number;
  user: StaffUser;
}

/**
 * A refusal, by the backend's machine-readable `code` (roadmap D7): INVALID_CREDENTIALS,
 * ACCOUNT_LOCKED, RATE_LIMITED, FACILITY_NOT_VERIFIED, INVITE_INVALID, VALIDATION_ERROR,
 * CHALLENGE_FAILED... The `message` text is never shown: it is English meant for logs.
 * NETWORK (status 0) means no answer at all, and is never treated as wrong credentials.
 */
export class StaffApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly retryAfter?: number,
    readonly fieldErrors: Record<string, string> = {},
  ) {
    super(code);
    this.name = 'StaffApiError';
  }
}

let accessToken: string | null = null;
let refreshing: Promise<boolean> | null = null;

async function send(path: string, body?: unknown, turnstileToken?: string): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  try {
    return await fetch(BASE + path, {
      method: 'POST',
      credentials: 'same-origin',
      signal: controller.signal,
      headers: {
        Accept: 'application/json',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(turnstileToken ? { [TURNSTILE_HEADER]: turnstileToken } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new StaffApiError(0, 'NETWORK');
  } finally {
    clearTimeout(timer);
  }
}

async function post<T>(path: string, body?: unknown, turnstileToken?: string): Promise<T> {
  const res = await send(path, body, turnstileToken);
  const text = await res.text().catch(() => '');
  let data: unknown = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null; // an HTML error page from a proxy, say
  }
  if (res.ok) return data as T;

  const payload = (data && typeof data === 'object' ? data : {}) as Record<string, unknown>;
  const code = typeof payload.code === 'string' ? payload.code : 'UNKNOWN';
  const retryHeader = Number(res.headers.get('Retry-After'));
  const retryAfter = Number.isFinite(retryHeader) && retryHeader > 0 ? retryHeader : undefined;
  const fieldErrors =
    payload.field_errors && typeof payload.field_errors === 'object'
      ? (payload.field_errors as Record<string, string>)
      : {};
  throw new StaffApiError(res.status, code, retryAfter, fieldErrors);
}

export const staffAuth = {
  get: (): string | null => accessToken,
  hasSession: (): boolean => accessToken !== null,
  clear(): void {
    accessToken = null;
    refreshing = null;
  },

  /**
   * Exchanges the refresh cookie for a new access token. Called at mount so a reload keeps the
   * session. Resolves false when there is no live session, which is the ordinary "not signed in"
   * case, not an error. Concurrent callers share one request: the backend rotates the cookie on
   * every refresh and treats a replayed one as theft (AUTH-R19).
   */
  restore(): Promise<boolean> {
    if (refreshing) return refreshing;
    refreshing = (async () => {
      try {
        const pair = await post<{ access_token?: string; expires_in?: number }>('/auth/refresh');
        if (!pair?.access_token) return false;
        accessToken = pair.access_token;
        return true;
      } catch {
        return false;
      } finally {
        refreshing = null;
      }
    })();
    return refreshing;
  },
};

/** POST /facilities/search is public because sign-in needs a facility_id before there is a token. */
export const searchFacilities = (name: string) =>
  post<FacilitySearchResult[]>('/facilities/search', { name });

/** Staff sign-in is facility-scoped: the token that comes back is for that one facility. */
export async function login(
  email: string,
  password: string,
  facilityId: number,
  turnstileToken: string | undefined,
): Promise<StaffAuthResponse> {
  const res = await post<StaffAuthResponse>('/auth/login', { email, password, facility_id: facilityId }, turnstileToken);
  accessToken = res.token;
  return res;
}

/**
 * Activates an invited account. The person is not signed in here: staff sign-in is
 * facility-scoped and the login form is where the facility is chosen (legacy PR #120).
 *
 * The backend answers an accept with a full session, refresh cookie included. Nothing here uses
 * it, so it is revoked at once (POST /auth/logout revokes the cookie's token and clears the
 * cookie) rather than left valid in the browser until it expires. A failed revoke does not undo
 * the activation, so it is not reported. Any in-memory session of this tab is left alone.
 */
export async function acceptInvite(token: string, password: string, turnstileToken: string | undefined): Promise<void> {
  await post<StaffAuthResponse>('/auth/accept-invite', { token, password }, turnstileToken);
  try {
    await post('/auth/logout');
  } catch {
    /* the account is active either way; the unused session expires on its own */
  }
}

/** Revokes the refresh cookie server-side. Local state is cleared whether or not that worked. */
export async function logout(): Promise<void> {
  try {
    await post('/auth/logout');
  } catch {
    /* offline or already signed out: nothing more to do here */
  } finally {
    staffAuth.clear();
  }
}
