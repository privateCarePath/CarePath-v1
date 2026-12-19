import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { holdTabLocks } from '../lib/tabLock.test-helper';
import { licenceTakenBy, platformApi } from './platform';

function respond(status: number, body?: unknown) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

let fetchMock: ReturnType<typeof vi.spyOn>;
function call(i = -1) {
  const [url, init] = fetchMock.mock.calls.at(i) as [string, RequestInit];
  return { url, init, headers: init.headers as Record<string, string>, body: init.body ? JSON.parse(init.body as string) : undefined };
}

beforeEach(() => {
  platformApi.signOut();
  fetchMock = vi.spyOn(globalThis, 'fetch');
});
afterEach(() => vi.restoreAllMocks());

const SUMMARY = {
  id: 4,
  name: 'Nile Clinic',
  type: 'CLINIC',
  address: 'Giza',
  phone: '0101234567',
  license_number: 'MOH-1',
  verification_status: 'PENDING',
  verified_at: null,
  verified_by: null,
  rejection_reason: null,
  created_at: '2026-12-01T10:00:00Z',
  first_admin_status: 'INVITED',
};

describe('platformApi', () => {
  // Review #7 findings F7 and B3: two tabs presenting one cookie at once looks like theft and ends both.
  it('refresh waits for the lock every tab shares before sending the cookie', async () => {
    const locks = holdTabLocks();
    try {
      fetchMock.mockResolvedValue(respond(200, { token: 'p-9', email: 'ops@platform.test' }));
      const pending = platformApi.refresh();
      await new Promise((r) => setTimeout(r, 0));

      expect(locks.requested).toEqual(['carepath-platform-refresh']);
      expect(fetchMock).not.toHaveBeenCalled();
      locks.grant();
      expect(await pending).toEqual({ email: 'ops@platform.test' });
    } finally {
      locks.restore();
    }
  });

  it('signs in and sends the token on later calls', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, { token: 'p-1', expires_in: 900 })).mockResolvedValueOnce(respond(200, [SUMMARY]));

    await platformApi.login('ops@carepath.test', 'pw');
    expect(call().url).toBe('/api/v1/platform/auth/login');
    expect(call().body).toEqual({ email: 'ops@carepath.test', password: 'pw' });
    expect(platformApi.hasSession()).toBe(true);

    const list = await platformApi.listClinics('PENDING');
    expect(call().url).toBe('/api/v1/platform/facilities?status=PENDING');
    expect(call().headers.Authorization).toBe('Bearer p-1');
    expect(list[0]).toMatchObject({ id: 4, licenseNumber: 'MOH-1', status: 'PENDING', firstAdminStatus: 'INVITED' });
  });

  it('platformApi.onboard sends snake_case with license_number and first_admin.also_doctor', async () => {
    fetchMock.mockResolvedValue(
      respond(201, { facility_id: 9, verification_status: 'PENDING', invite_url: 'https://x/invite#token=t', expires_at: '2026-12-20T10:00:00Z' }),
    );

    const out = await platformApi.onboard({
      type: 'CLINIC',
      name: 'Nile Clinic',
      address: 'Giza',
      phone: '0101234567',
      licenseNumber: 'MOH-1',
      firstAdmin: { fullName: 'Dr. Mona', email: 'mona@x.test', alsoDoctor: true, specialty: 'Cardiology' },
    });

    expect(call().url).toBe('/api/v1/platform/facilities');
    expect(call().body).toEqual({
      type: 'CLINIC',
      name: 'Nile Clinic',
      address: 'Giza',
      phone: '0101234567',
      license_number: 'MOH-1',
      first_admin: { full_name: 'Dr. Mona', email: 'mona@x.test', also_doctor: true, specialty: 'Cardiology' },
    });
    expect(out).toEqual({ clinicId: 9, invite: { inviteUrl: 'https://x/invite#token=t', expiresAt: '2026-12-20T10:00:00Z' } });
  });

  it('maps the detail, with history and the first admin', async () => {
    fetchMock.mockResolvedValue(
      respond(200, {
        facility: SUMMARY,
        first_admin: { full_name: 'Dr. Mona', email: 'mona@x.test', status: 'INVITED', invite_expires_at: '2026-12-20T10:00:00Z' },
        history: [{ action: 'REINVITE', at: '2026-12-02T10:00:00Z', reason: null }],
      }),
    );

    const detail = await platformApi.clinic(4);

    expect(call().url).toBe('/api/v1/platform/facilities/4');
    expect(detail.clinic.name).toBe('Nile Clinic');
    expect(detail.firstAdmin).toEqual({ fullName: 'Dr. Mona', email: 'mona@x.test', status: 'INVITED', inviteExpiresAt: '2026-12-20T10:00:00Z' });
    expect(detail.history).toEqual([{ action: 'REINVITE', at: '2026-12-02T10:00:00Z', reason: null }]);
  });

  it('posts the decisions to their routes', async () => {
    fetchMock.mockImplementation(async () => respond(200, SUMMARY));

    await platformApi.verify(4);
    expect(call().url).toBe('/api/v1/platform/facilities/4/verify');
    await platformApi.reject(4, 'Licence unreadable');
    expect(call().body).toEqual({ reason: 'Licence unreadable' });
    await platformApi.suspend(4);
    expect(call().url).toBe('/api/v1/platform/facilities/4/suspend');
    expect(call().body).toEqual({});

    fetchMock.mockResolvedValue(respond(201, { invite_url: 'https://x/invite#token=u', expires_at: '2026-12-21T10:00:00Z' }));
    const link = await platformApi.reinviteFirstAdmin(4);
    expect(call().url).toBe('/api/v1/platform/facilities/4/first-admin/invite');
    expect(link.inviteUrl).toBe('https://x/invite#token=u');
  });

  it('verify sends the checks', async () => {
    fetchMock.mockImplementation(async () => respond(200, SUMMARY));
    await platformApi.verify(4, ['LICENCE', 'PHONE', 'ADDRESS']);
    expect(call().url).toBe('/api/v1/platform/facilities/4/verify');
    expect(call().body).toEqual({ checks: ['LICENCE', 'PHONE', 'ADDRESS'] });
  });

  it('reinstate sends no body', async () => {
    fetchMock.mockImplementation(async () => respond(200, SUMMARY));
    await platformApi.verify(4);
    expect(call().body).toBeUndefined();
  });

  it('licenceTakenBy reads existing', async () => {
    fetchMock.mockResolvedValue(
      respond(409, { status: 409, code: 'FACILITY_LICENSE_EXISTS', existing: { id: 9, name: 'Nour', status: 'VERIFIED' } }),
    );
    const err = await platformApi
      .onboard({ type: 'CLINIC', name: 'X', firstAdmin: { fullName: 'A', email: 'a@b.test', alsoDoctor: false } })
      .catch((e: unknown) => e);
    expect(licenceTakenBy(err)).toEqual({ id: 9, name: 'Nour', status: 'VERIFIED' });
    expect(licenceTakenBy(new Error('x'))).toBeNull();
  });

  it('platform token never touches localStorage or sessionStorage', async () => {
    const setLocal = vi.spyOn(Storage.prototype, 'setItem');
    fetchMock.mockResolvedValue(respond(200, { token: 'p-secret', expires_in: 900 }));

    await platformApi.login('ops@carepath.test', 'pw');

    expect(setLocal).not.toHaveBeenCalled();
    expect(JSON.stringify({ ...localStorage })).not.toContain('p-secret');
    expect(JSON.stringify({ ...sessionStorage })).not.toContain('p-secret');
  });

  it('signOut forgets the token', async () => {
    fetchMock.mockResolvedValue(respond(200, { token: 'p-1', expires_in: 900 }));
    await platformApi.login('a@b.test', 'pw');

    platformApi.signOut();

    expect(platformApi.hasSession()).toBe(false);
  });
});
