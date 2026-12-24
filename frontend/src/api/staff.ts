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

import { readClaims } from '../lib/jwt';
import { withTabLock } from '../lib/tabLock';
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
/** Gives up the refresh on its way when the session is cleared, so it can't bring that session back. */
let givingUp = new AbortController();
/**
 * Who this tab is signed in as, and at which clinic, from its first token. The refresh cookie is
 * shared by every tab and belongs to the last sign-in, so a refresh can answer for another clinic
 * (review #7, finding F1) or another person at the same clinic, as on a shared reception PC
 * (fresh review, finding I1). Either would put someone else's name in the access log.
 */
let pinned: { sub: number | null; facility: number | null } | null = null;
/** Set when a refresh answered for another session: the cookie is another tab's now. */
let elsewhere = false;

function adopt(token: string): boolean {
  const claims = readClaims(token);
  const next = { sub: claims?.sub ?? null, facility: claims?.facilityId ?? null };
  if (pinned !== null && (next.sub !== pinned.sub || next.facility !== pinned.facility)) {
    accessToken = null;
    elsewhere = true;
    return false;
  }
  accessToken = token;
  pinned = next;
  return true;
}

/** The lock every tab renews the shared refresh cookie under. */
const COOKIE_LOCK = 'carepath-staff-refresh';

const post = <T>(path: string, body?: unknown, turnstile?: string): Promise<T> =>
  request<T>('POST', path, { body, turnstile });

async function renew(signal: AbortSignal): Promise<boolean> {
  try {
    const pair = await withTabLock(COOKIE_LOCK, () =>
      request<{ access_token?: string; expires_in?: number }>('POST', '/auth/refresh', { signal }),
    );
    if (signal.aborted || !pair?.access_token) return false;
    return adopt(pair.access_token);
  } catch {
    return false;
  }
}

export const staffAuth = {
  get: (): string | null => accessToken,
  hasSession: (): boolean => accessToken !== null,
  /** True after a refresh answered for another clinic: this tab must sign in again. */
  signedInElsewhere: (): boolean => elsewhere,
  clear(): void {
    givingUp.abort();
    givingUp = new AbortController();
    accessToken = null;
    refreshing = null;
    pinned = null;
    elsewhere = false;
  },

  /**
   * Exchanges the refresh cookie for a new access token. Called at mount so a reload keeps the
   * session. Resolves false when there is no live session, which is the ordinary "not signed in"
   * case, not an error. Concurrent callers share one request: the backend rotates the cookie on
   * every refresh and treats a replayed one as theft (AUTH-R19).
   */
  restore(): Promise<boolean> {
    if (refreshing) return refreshing;
    const mine: Promise<boolean> = renew(givingUp.signal).finally(() => {
      if (refreshing === mine) refreshing = null;
    });
    refreshing = mine;
    return mine;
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
  staffAuth.clear();
  adopt(res.token);
  return res;
}

/**
 * Sets the password of an invite's or a password link's account. The person is not signed in here: staff sign-in is
 * facility-scoped and the login form is where the facility is chosen (legacy PR #120).
 *
 * The backend answers an accept with a full session, refresh cookie included. Nothing here uses
 * it, so it is revoked at once (POST /auth/logout revokes the cookie's token and clears the
 * cookie) rather than left valid in the browser until it expires. A failed revoke does not undo
 * the change, so it is not reported. Whoever was signed in here lost their cookie to it, so the
 * page then drops this tab's session too.
 */
export async function acceptInvite(token: string, password: string, turnstileToken: string | undefined): Promise<void> {
  await post<StaffAuthResponse>('/auth/accept-invite', { token, password }, turnstileToken);
  try {
    await post('/auth/logout');
  } catch {
    /* the account is active either way; the unused session expires on its own */
  }
}

/** Whether this server can email a link to someone who forgot their password. */
export async function passwordResetByEmail(): Promise<boolean> {
  return (await request<{ password_reset: boolean }>('GET', '/auth/options')).password_reset === true;
}

/** Asks for that link. The answer is the same whether or not the email is known (SER-3). */
export async function forgotPassword(facilityId: number, email: string, turnstileToken?: string): Promise<void> {
  await post('/auth/forgot-password', { facility_id: facilityId, email }, turnstileToken);
}

/**
 * Sets a new password with a link that came by email. It gives no session, so the sign-out after it is for
 * whoever was signed in on this browser: nobody should go on working under their name.
 */
export async function resetPassword(token: string, password: string, turnstileToken?: string): Promise<void> {
  await post('/auth/reset-password', { token, password }, turnstileToken);
  try {
    await post('/auth/logout');
  } catch {
    /* the password is changed either way */
  }
}

/**
 * Changes the signed-in person's own password. The server ends every other session of theirs and
 * answers with a new one for this browser, cookie included. So it holds the lock the tabs renew under:
 * a renewal waiting in another tab then sends the new cookie, not the one that just died. The lock is
 * let go before a renewal of our own, which takes it too.
 */
export async function changePassword(current: string, next: string): Promise<void> {
  const ask = () =>
    withTabLock(COOKIE_LOCK, async () => {
      const pair = await request<{ access_token: string }>('POST', '/auth/change-password', {
        token: staffAuth.get,
        body: { current_password: current, new_password: next },
      });
      adopt(pair.access_token);
    });
  try {
    await ask();
  } catch (err) {
    // The access token ran out while they typed: renewed once, like any other request.
    if (!(err instanceof ApiError && err.status === 401 && (await staffAuth.restore()))) throw err;
    await ask();
  }
}

/**
 * Revokes the refresh cookie server-side. Local state is cleared whether or not that worked.
 * After a refresh answered for another clinic the cookie is another tab's session, so it is left
 * alone and only this tab signs out.
 */
export async function logout(): Promise<void> {
  try {
    if (!elsewhere) await post('/auth/logout');
  } catch {
    /* offline or already signed out: nothing more to do here */
  } finally {
    staffAuth.clear();
  }
}
