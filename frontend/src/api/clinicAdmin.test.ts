import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { clinicAdminApi } from './clinicAdmin';
import { login, staffAuth } from './staff';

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

beforeEach(async () => {
  staffAuth.clear();
  fetchMock = vi.spyOn(globalThis, 'fetch');
  fetchMock.mockResolvedValueOnce(
    respond(200, { token: 's-1', expires_in: 900, user: { id: 7, facility_id: 3, full_name: 'A', email: 'a@x.test', active: true } }),
  );
  await login('a@x.test', 'pw', 3, undefined);
});
afterEach(() => vi.restoreAllMocks());

describe('clinicAdminApi', () => {
  it('clinicAdminApi.invite sends staff_types', async () => {
    fetchMock.mockResolvedValue(
      respond(201, { user_id: 12, staff_role_id: 30, invite_url: 'https://x/invite#token=t', expires_at: '2026-12-20T10:00:00Z' }),
    );

    const out = await clinicAdminApi.invite({ fullName: 'Nurse Hoda', email: 'hoda@x.test', staffTypes: ['NURSE', 'RECEPTIONIST'] });

    expect(call().url).toBe('/api/v1/users/invite');
    expect(call().headers.Authorization).toBe('Bearer s-1');
    expect(call().body).toEqual({ full_name: 'Nurse Hoda', email: 'hoda@x.test', staff_types: ['NURSE', 'RECEPTIONIST'] });
    expect(out).toEqual({ userId: 12, invite: { inviteUrl: 'https://x/invite#token=t', expiresAt: '2026-12-20T10:00:00Z' } });
  });

  it('maps the roster and pending lists', async () => {
    fetchMock.mockResolvedValueOnce(
      respond(200, [
        { staff_role_id: 1, user_id: 7, person_id: 2, full_name: 'A', staff_type: 'ADMIN', specialty: null, job_title: null, joined_at: '2026-12-01T10:00:00Z' },
      ]),
    );
    expect(await clinicAdminApi.roster()).toEqual([
      { staffRoleId: 1, userId: 7, personId: 2, fullName: 'A', staffType: 'ADMIN', specialty: null, joinedAt: '2026-12-01T10:00:00Z' },
    ]);
    expect(call().url).toBe('/api/v1/clinic/staff');

    fetchMock.mockResolvedValueOnce(
      respond(200, [
        {
          staff_role_id: 5,
          user_id: 12,
          person_id: 9,
          staff_type: 'NURSE',
          full_name: 'Hoda',
          email: 'hoda@x.test',
          specialty: null,
          job_title: null,
          invited_at: '2026-12-02T10:00:00Z',
          invite_expires_at: '2026-12-05T10:00:00Z',
        },
      ]),
    );
    expect(await clinicAdminApi.pending()).toEqual([
      {
        staffRoleId: 5,
        userId: 12,
        personId: 9,
        staffType: 'NURSE',
        fullName: 'Hoda',
        email: 'hoda@x.test',
        specialty: null,
        invitedAt: '2026-12-02T10:00:00Z',
        inviteExpiresAt: '2026-12-05T10:00:00Z',
      },
    ]);
    expect(call().url).toBe('/api/v1/clinic/staff/pending');
  });

  it('posts re-send, cancel and remove to their routes', async () => {
    fetchMock.mockResolvedValueOnce(respond(201, { user_id: 12, staff_role_id: null, invite_url: 'https://x/invite#token=u', expires_at: 'e' }));
    expect(await clinicAdminApi.reinvite(12)).toEqual({ inviteUrl: 'https://x/invite#token=u', expiresAt: 'e' });
    expect(call().url).toBe('/api/v1/users/12/invite');

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));
    await clinicAdminApi.cancel(5);
    expect(call().url).toBe('/api/v1/clinic/staff/5/cancel');

    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));
    await clinicAdminApi.revoke(1, 'Left the clinic');
    expect(call().url).toBe('/api/v1/clinic/staff/1/revoke');
    expect(call().body).toEqual({ reason: 'Left the clinic' });
  });

  it('reads the admin\'s own profile', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, { id: 7, facility_id: 3, full_name: 'A', email: 'a@x.test', active: true }));

    expect(await clinicAdminApi.me(7)).toEqual({ id: 7, fullName: 'A', email: 'a@x.test' });
    expect(call().url).toBe('/api/v1/users/7');
  });

  it('refreshes the staff token once on a 401', async () => {
    fetchMock
      .mockResolvedValueOnce(respond(401, { code: 'UNAUTHORIZED' }))
      .mockResolvedValueOnce(respond(200, { access_token: 's-2', expires_in: 900 }))
      .mockResolvedValueOnce(respond(200, []));

    await clinicAdminApi.roster();

    expect(call(-2).url).toBe('/api/v1/auth/refresh');
    expect(call().headers.Authorization).toBe('Bearer s-2');
  });
});
