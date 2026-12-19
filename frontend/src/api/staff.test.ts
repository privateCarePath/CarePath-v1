import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { holdTabLocks } from '../lib/tabLock.test-helper';
import { TURNSTILE_HEADER } from '../lib/turnstile';
import { acceptInvite, login, logout, searchFacilities, staffAuth, StaffApiError } from './staff';

// The staff realm against the A2 backend (roadmap A9; legacy api/http.ts + api/auth.ts).

function respond(status: number, body?: unknown, headers: Record<string, string> = {}) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

let fetchMock: ReturnType<typeof vi.spyOn>;

function lastCall() {
  const [url, init] = fetchMock.mock.calls.at(-1) as [string, RequestInit];
  return { url, init, headers: init.headers as Record<string, string> };
}

const SESSION = {
  token: 'access-1',
  expires_in: 900,
  user: { id: 7, facility_id: 3, full_name: 'Dr. Mona', email: 'mona@clinic.test', active: true },
};

beforeEach(() => {
  staffAuth.clear();
  fetchMock = vi.spyOn(globalThis, 'fetch');
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe('login', () => {
  it('posts email, password and facility_id with the Turnstile token, and keeps the access token', async () => {
    fetchMock.mockResolvedValue(respond(200, SESSION));

    const res = await login('mona@clinic.test', 'pw-123456', 3, 'ts-token');

    const { url, init, headers } = lastCall();
    expect(url).toBe('/api/v1/auth/login');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ email: 'mona@clinic.test', password: 'pw-123456', facility_id: 3 });
    expect(headers[TURNSTILE_HEADER]).toBe('ts-token');
    expect(res.user.full_name).toBe('Dr. Mona');
    expect(staffAuth.get()).toBe('access-1');
  });

  it('sends no Turnstile header when the build has no site key', async () => {
    fetchMock.mockResolvedValue(respond(200, SESSION));

    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    expect(lastCall().headers).not.toHaveProperty(TURNSTILE_HEADER);
  });

  it("carries the server's code and Retry-After on a refusal, and keeps no session", async () => {
    fetchMock.mockResolvedValue(
      respond(429, { status: 429, error: 'Too Many Requests', message: 'x', code: 'ACCOUNT_LOCKED' }, { 'Retry-After': '120' }),
    );

    const err = await login('mona@clinic.test', 'wrong', 3, undefined).catch((e: unknown) => e);

    expect(err).toBeInstanceOf(StaffApiError);
    expect(err).toMatchObject({ status: 429, code: 'ACCOUNT_LOCKED', retryAfter: 120 });
    expect(staffAuth.hasSession()).toBe(false);
  });

  it('keeps the per-field messages of a validation error', async () => {
    fetchMock.mockResolvedValue(
      respond(400, { status: 400, code: 'VALIDATION_ERROR', field_errors: { email: 'must be a well-formed email address' } }),
    );

    const err = await login('nope', 'pw', 3, undefined).catch((e: unknown) => e);

    expect(err).toMatchObject({ code: 'VALIDATION_ERROR', fieldErrors: { email: 'must be a well-formed email address' } });
  });

  it('reports a failed connection as NETWORK, never as wrong credentials', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    const err = await login('mona@clinic.test', 'pw', 3, undefined).catch((e: unknown) => e);

    expect(err).toMatchObject({ status: 0, code: 'NETWORK' });
  });

  it('reports a body without a code (a proxy error page) as UNKNOWN', async () => {
    fetchMock.mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502 }));

    const err = await login('mona@clinic.test', 'pw', 3, undefined).catch((e: unknown) => e);

    expect(err).toMatchObject({ status: 502, code: 'UNKNOWN' });
  });
});

describe('searchFacilities', () => {
  it('posts the name to the public facility search and returns the hits', async () => {
    const hits = [{ id: 3, name: 'Nile Clinic', type: 'CLINIC', address: 'Giza' }];
    fetchMock.mockResolvedValue(respond(200, hits));

    const res = await searchFacilities('nile');

    const { url, init } = lastCall();
    expect(url).toBe('/api/v1/facilities/search');
    expect(JSON.parse(init.body as string)).toEqual({ name: 'nile' });
    expect(res).toEqual(hits);
  });
});

describe('acceptInvite', () => {
  function call(i: number) {
    const [url, init] = fetchMock.mock.calls[i] as [string, RequestInit];
    return { url, init, headers: init.headers as Record<string, string> };
  }

  it('posts the token and the new password with the Turnstile token, and signs nobody in', async () => {
    fetchMock.mockResolvedValue(respond(200, SESSION));

    await acceptInvite('invite-token', 'new-password-1', 'ts-token');

    const { url, init, headers } = call(0);
    expect(url).toBe('/api/v1/auth/accept-invite');
    expect(JSON.parse(init.body as string)).toEqual({ token: 'invite-token', password: 'new-password-1' });
    expect(headers[TURNSTILE_HEADER]).toBe('ts-token');
    // Staff sign-in is facility-scoped: the person signs in on the login form next.
    expect(staffAuth.hasSession()).toBe(false);
  });

  it('revokes the session the backend opened with the accept, so its refresh cookie does not linger', async () => {
    fetchMock.mockImplementation(async () => respond(200, SESSION));

    await acceptInvite('invite-token', 'new-password-1', 'ts-token');

    expect(fetchMock).toHaveBeenCalledTimes(2);
    const { url, init, headers } = call(1);
    expect(url).toBe('/api/v1/auth/logout');
    expect(init.method).toBe('POST');
    expect(init.credentials).toBe('same-origin');
    expect(headers[TURNSTILE_HEADER]).toBeUndefined();
  });

  it('still reports the account as activated when the revoke cannot reach the server', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, SESSION)).mockRejectedValueOnce(new TypeError('Failed to fetch'));

    await expect(acceptInvite('invite-token', 'new-password-1', undefined)).resolves.toBeUndefined();
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('revokes nothing when the accept is refused', async () => {
    fetchMock.mockResolvedValue(respond(400, { status: 400, code: 'INVITE_INVALID' }));

    await expect(acceptInvite('used-token', 'new-password-1', undefined)).rejects.toMatchObject({ code: 'INVITE_INVALID' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});

describe('restoring a session from the refresh cookie', () => {
  it('exchanges the cookie for an access token, sending no body', async () => {
    fetchMock.mockResolvedValue(respond(200, { access_token: 'access-2', expires_in: 900 }));

    expect(await staffAuth.restore()).toBe(true);

    const { url, init } = lastCall();
    expect(url).toBe('/api/v1/auth/refresh');
    expect(init.method).toBe('POST');
    expect(init.body).toBeUndefined();
    expect(staffAuth.get()).toBe('access-2');
  });

  it('is an ordinary "not signed in" when the cookie is missing or refused', async () => {
    fetchMock.mockResolvedValue(respond(401, { status: 401, code: 'UNAUTHORIZED' }));

    expect(await staffAuth.restore()).toBe(false);
    expect(staffAuth.hasSession()).toBe(false);
  });

  // Review #7 findings F7 and B3: two tabs presenting one cookie at once looks like theft and ends both.
  it('waits for the refresh lock every tab shares before sending the cookie', async () => {
    const locks = holdTabLocks();
    try {
      fetchMock.mockResolvedValue(respond(200, { access_token: 'access-9', expires_in: 900 }));
      const pending = staffAuth.restore();
      await new Promise((r) => setTimeout(r, 0));

      expect(locks.requested).toEqual(['carepath-staff-refresh']);
      expect(fetchMock).not.toHaveBeenCalled();
      locks.grant();
      expect(await pending).toBe(true);
      expect(fetchMock).toHaveBeenCalledTimes(1);
    } finally {
      locks.restore();
    }
  });

  it('sends one refresh for several callers at once', async () => {
    fetchMock.mockResolvedValue(respond(200, { access_token: 'access-3', expires_in: 900 }));

    const results = await Promise.all([staffAuth.restore(), staffAuth.restore(), staffAuth.restore()]);

    expect(results).toEqual([true, true, true]);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});

/** An unsigned token with the claims the UI reads; nothing here checks signatures. */
function jwt(claims: Record<string, unknown>): string {
  const part = (o: unknown) => btoa(JSON.stringify(o)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
  return `${part({ alg: 'HS256' })}.${part(claims)}.sig`;
}

// Review #7 finding F1: the refresh cookie is shared by every tab, and it belongs to the clinic
// signed into last. A tab still showing another clinic must not take that clinic's token.
describe('a refresh that answers for another clinic', () => {
  const signedInto = (facilityId: number) =>
    respond(200, { ...SESSION, token: jwt({ sub: 7, facility_id: facilityId }), user: { ...SESSION.user, facility_id: facilityId } });

  it('is refused, and the tab keeps no token', async () => {
    fetchMock
      .mockResolvedValueOnce(signedInto(3))
      .mockResolvedValueOnce(respond(200, { access_token: jwt({ sub: 7, facility_id: 5 }), expires_in: 900 }));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    expect(await staffAuth.restore()).toBe(false);
    expect(staffAuth.hasSession()).toBe(false);
    expect(staffAuth.signedInElsewhere()).toBe(true);
  });

  it('leaves the other tab signed in: signing this tab out revokes nothing', async () => {
    fetchMock
      .mockResolvedValueOnce(signedInto(3))
      .mockResolvedValueOnce(respond(200, { access_token: jwt({ sub: 7, facility_id: 5 }), expires_in: 900 }));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);
    await staffAuth.restore();

    await logout();

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(staffAuth.signedInElsewhere()).toBe(false);
  });

  // Fresh review of #7, finding I1: one clinic, another person (a shared reception PC).
  it('is refused when it answers for another person at the same clinic', async () => {
    fetchMock
      .mockResolvedValueOnce(signedInto(3))
      .mockResolvedValueOnce(respond(200, { access_token: jwt({ sub: 8, facility_id: 3 }), expires_in: 900 }));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    expect(await staffAuth.restore()).toBe(false);
    expect(staffAuth.hasSession()).toBe(false);
    expect(staffAuth.signedInElsewhere()).toBe(true);
  });

  it('is taken when it answers for the same clinic', async () => {
    const next = jwt({ sub: 7, facility_id: 3 });
    fetchMock.mockResolvedValueOnce(signedInto(3)).mockResolvedValueOnce(respond(200, { access_token: next, expires_in: 900 }));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    expect(await staffAuth.restore()).toBe(true);
    expect(staffAuth.get()).toBe(next);
  });

  it('pins the clinic a reload restored, so a later refresh for another one is refused', async () => {
    fetchMock
      .mockResolvedValueOnce(respond(200, { access_token: jwt({ sub: 7, facility_id: 3 }), expires_in: 900 }))
      .mockResolvedValueOnce(respond(200, { access_token: jwt({ sub: 7, facility_id: 5 }), expires_in: 900 }));

    expect(await staffAuth.restore()).toBe(true);
    expect(await staffAuth.restore()).toBe(false);
  });
});

describe('logout', () => {
  it('asks the server to revoke the refresh cookie and forgets the access token', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, SESSION)).mockResolvedValueOnce(respond(200, { status: 'logged_out' }));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    await logout();

    expect(lastCall().url).toBe('/api/v1/auth/logout');
    expect(staffAuth.hasSession()).toBe(false);
  });

  it('forgets the access token even when the server cannot be reached', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, SESSION)).mockRejectedValueOnce(new TypeError('offline'));
    await login('mona@clinic.test', 'pw-123456', 3, undefined);

    await expect(logout()).resolves.toBeUndefined();
    expect(staffAuth.hasSession()).toBe(false);
  });
});
