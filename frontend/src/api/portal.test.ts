import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { holdTabLocks } from '../lib/tabLock.test-helper';
import { ApiError } from './http';
import { portalApi } from './portal';

function respond(status: number, body?: unknown) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

let fetchMock: ReturnType<typeof vi.spyOn>;
const calls = () =>
  (fetchMock.mock.calls as [string, RequestInit][]).map(([url, init]) => ({
    url,
    auth: (init.headers as Record<string, string>).Authorization,
    body: init.body ? JSON.parse(init.body as string) : undefined,
  }));

const ISSUED = { token: 'pt-1', expires_in: 900 };
const ME = {
  full_name: 'Mona Ali',
  email: 'mona@x.test',
  identity_verified: true,
  identity_verified_at: '2026-12-20T09:00:00Z',
  identity_verified_clinic: 'Nile',
  clinics: [{ id: 3, name: 'Nile' }],
};

beforeEach(() => {
  portalApi.signOut();
  fetchMock = vi.spyOn(globalThis, 'fetch');
});
afterEach(() => vi.restoreAllMocks());

describe('portalApi', () => {
  it('sets up with the link token in the body, and is signed in', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, ISSUED)).mockResolvedValueOnce(respond(200, ME));
    await portalApi.setup('one-time', 'mona@x.test', 'pw-12345');
    expect(portalApi.hasSession()).toBe(true);
    expect((await portalApi.me()).clinics).toEqual([{ id: 3, name: 'Nile' }]);
    expect(calls()).toEqual([
      { url: '/api/v1/portal/auth/setup', auth: undefined, body: { token: 'one-time', email: 'mona@x.test', password: 'pw-12345' } },
      { url: '/api/v1/portal/me', auth: 'Bearer pt-1', body: undefined },
    ]);
  });

  it('a 401 on me refreshes once and tries again', async () => {
    fetchMock
      .mockResolvedValueOnce(respond(200, ISSUED))
      .mockResolvedValueOnce(respond(401, { code: 'UNAUTHENTICATED' }))
      .mockResolvedValueOnce(respond(200, { token: 'pt-2', expires_in: 900 }))
      .mockResolvedValueOnce(respond(200, ME));
    await portalApi.login('mona@x.test', 'pw-12345');
    expect((await portalApi.me()).fullName).toBe('Mona Ali');
    expect(calls().map((c) => [c.url, c.auth])).toEqual([
      ['/api/v1/portal/auth/login', undefined],
      ['/api/v1/portal/me', 'Bearer pt-1'],
      ['/api/v1/portal/auth/refresh', undefined],
      ['/api/v1/portal/me', 'Bearer pt-2'],
    ]);
  });

  it('a refused refresh drops the token and the first refusal stands', async () => {
    fetchMock.mockImplementation(async (url: unknown) =>
      String(url).endsWith('/login') ? respond(200, ISSUED) : respond(401, { code: 'UNAUTHENTICATED' }),
    );
    await portalApi.login('mona@x.test', 'pw-12345');
    await expect(portalApi.me()).rejects.toMatchObject({ status: 401 } satisfies Partial<ApiError>);
    expect(portalApi.hasSession()).toBe(false);
  });

  // The cookie rotates and a second presenter ends the session, so tabs take turns.
  it('refresh waits for the lock every tab shares, and two callers share one', async () => {
    const locks = holdTabLocks();
    try {
      fetchMock.mockResolvedValue(respond(200, ISSUED));
      const both = Promise.all([portalApi.refresh(), portalApi.refresh()]);
      await new Promise((r) => setTimeout(r, 0));
      expect(locks.requested).toEqual(['carepath-portal-refresh']);
      expect(fetchMock).not.toHaveBeenCalled();
      locks.grant();
      expect(await both).toEqual([true, true]);
      expect(fetchMock).toHaveBeenCalledTimes(1);
    } finally {
      locks.restore();
    }
  });

  it('logout drops the token and reports that the server was not reached', async () => {
    fetchMock.mockResolvedValueOnce(respond(200, ISSUED)).mockRejectedValueOnce(new TypeError('offline'));
    await portalApi.login('mona@x.test', 'pw-12345');
    await expect(portalApi.logout()).rejects.toMatchObject({ code: 'NETWORK' });
    expect(portalApi.hasSession()).toBe(false);
  });

  it('reads the visits, and one visit with its notes', async () => {
    const row = {
      id: 8,
      clinic: 'Nile',
      doctor_name: 'Dr Hany',
      visit_datetime: '2026-12-20T09:00:00Z',
      has_notes: true,
      created_at: '2026-12-20T09:05:00Z',
      corrections: [{ id: 9, doctor_name: 'Dr Hany', diagnosis: 'Flu', has_notes: false, reason: 'Typo', created_at: '2026-12-21T09:00:00Z' }],
    };
    fetchMock
      .mockResolvedValueOnce(respond(200, ISSUED))
      .mockResolvedValueOnce(respond(200, [row]))
      .mockResolvedValueOnce(respond(200, { ...row, notes: 'Rest', department_name: 'Heart unit', diagnosis: 'Cold' }));
    await portalApi.login('mona@x.test', 'pw-12345');
    expect(await portalApi.visits()).toEqual([
      {
        id: 8,
        clinic: 'Nile',
        doctorName: 'Dr Hany',
        doctorSpecialty: null,
        departmentName: null,
        visitDatetime: '2026-12-20T09:00:00Z',
        diagnosis: null,
        hasNotes: true,
        notes: null,
        correctionReason: null,
        createdAt: '2026-12-20T09:05:00Z',
        review: null,
        withdrawn: false,
        versionOnly: false,
        corrections: [
          {
            id: 9,
            doctorName: 'Dr Hany',
            doctorSpecialty: null,
            diagnosis: 'Flu',
            hasNotes: false,
            notes: null,
            reason: 'Typo',
            createdAt: '2026-12-21T09:00:00Z',
            review: null,
          },
        ],
      },
    ]);
    expect(await portalApi.visit(8)).toMatchObject({ notes: 'Rest', departmentName: 'Heart unit', diagnosis: 'Cold' });
    expect(calls().slice(1).map((c) => [c.url, c.auth])).toEqual([
      ['/api/v1/portal/visits', 'Bearer pt-1'],
      ['/api/v1/portal/visits/8', 'Bearer pt-1'],
    ]);
  });

  it('reads a withdrawn visit, its report and the answers, and a correction without its reason', async () => {
    const review = {
      state: 'DISPUTED',
      reason: 'OTHER',
      detail: 'Not me',
      reviewed_at: '2026-12-22T09:00:00Z',
      answers: [{ kind: 'WITHDRAWAL', body: 'Wrong file', created_at: '2026-12-22T11:00:00Z' }],
    };
    const row = {
      id: 8,
      clinic: 'Nile',
      doctor_name: 'Dr Hany',
      visit_datetime: '2026-12-20T09:00:00Z',
      has_notes: false,
      created_at: '2026-12-20T09:05:00Z',
      withdrawn: true,
      version_only: true,
      review,
      corrections: [{ id: 9, doctor_name: 'Dr Hany', has_notes: false, created_at: '2026-12-21T09:00:00Z' }],
    };
    fetchMock.mockResolvedValueOnce(respond(200, ISSUED)).mockResolvedValueOnce(respond(200, [row]));
    await portalApi.login('mona@x.test', 'pw-12345');
    const [visit] = await portalApi.visits();
    expect(visit.withdrawn).toBe(true);
    expect(visit.versionOnly).toBe(true);
    expect(visit.corrections[0]).toMatchObject({ reason: null, review: null });
    expect(visit.review).toEqual({
      state: 'DISPUTED',
      reason: 'OTHER',
      detail: 'Not me',
      reviewedAt: '2026-12-22T09:00:00Z',
      answers: [{ kind: 'WITHDRAWAL', body: 'Wrong file', createdAt: '2026-12-22T11:00:00Z' }],
    });
  });

  it('confirms and reports a version by its own id, as the patient', async () => {
    fetchMock
      .mockResolvedValueOnce(respond(200, ISSUED))
      .mockResolvedValueOnce(respond(200, { state: 'CONFIRMED', reviewed_at: '2026-12-22T09:00:00Z', answers: [] }))
      .mockResolvedValueOnce(respond(200, { state: 'DISPUTED', reason: 'NOT_THIS_DOCTOR', reviewed_at: '2026-12-22T09:00:00Z' }))
      .mockResolvedValueOnce(respond(200, { state: 'DISPUTED', reason: 'OTHER', detail: 'x', reviewed_at: '2026-12-22T09:00:00Z' }));
    await portalApi.login('mona@x.test', 'pw-12345');
    expect(await portalApi.confirm(9)).toEqual({
      state: 'CONFIRMED',
      reason: null,
      detail: null,
      reviewedAt: '2026-12-22T09:00:00Z',
      answers: [],
    });
    expect((await portalApi.dispute(9, { reason: 'NOT_THIS_DOCTOR' })).answers).toEqual([]);
    await portalApi.dispute(9, { reason: 'OTHER', detail: 'x' });
    expect(calls().slice(1)).toEqual([
      { url: '/api/v1/portal/visits/9/confirm', auth: 'Bearer pt-1', body: undefined },
      { url: '/api/v1/portal/visits/9/dispute', auth: 'Bearer pt-1', body: { reason: 'NOT_THIS_DOCTOR' } },
      { url: '/api/v1/portal/visits/9/dispute', auth: 'Bearer pt-1', body: { reason: 'OTHER', detail: 'x' } },
    ]);
    expect((fetchMock.mock.calls[1] as [string, RequestInit])[1].method).toBe('POST');
  });
});
