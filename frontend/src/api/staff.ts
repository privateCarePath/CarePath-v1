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

import { ApiError, request } from './http';

/**
 * A public facility search hit: the five fields the backend exposes and nothing else. A PENDING
 * clinic is listed so its admins can sign in and set up their team before the review ends.
 */
export interface FacilitySearchResult {
  id: number;
  name: string;
  type: string;
  address: string | null;
  verification_status?: 'PENDING' | 'VERIFIED';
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
 * CHALLENGE_FAILED... Now the shared {@link ApiError}; the name stays for the staff screens.
 */
export { ApiError as StaffApiError };

let accessToken: string | null = null;
let refreshing: Promise<boolean> | null = null;

const post = <T>(path: string, body?: unknown, turnstile?: string): Promise<T> =>
  request<T>('POST', path, { body, turnstile });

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
