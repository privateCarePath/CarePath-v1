import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalAccessApi } from './portalAccess';

function respond(body: unknown) {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
}

let fetchMock: ReturnType<typeof vi.spyOn>;
function lastCall() {
  const [url, init] = fetchMock.mock.calls.at(-1) as [string, RequestInit];
  return { url, method: init.method, body: init.body ? JSON.parse(init.body as string) : undefined };
}

beforeEach(() => {
  fetchMock = vi.spyOn(globalThis, 'fetch');
});
afterEach(() => vi.restoreAllMocks());

const STATUS = {
  identity_verified: true,
  identity_verified_at: '2026-12-20T09:00:00Z',
  identity_verified_clinic: 'Nile Family Clinic',
  access: 'SETUP_LINK_GIVEN',
  setup_link_expires_at: '2026-12-26T09:00:00Z',
  card_checked_until: '2026-12-24T09:00:00Z',
};

describe('portalAccessApi', () => {
  it('reads the state of one patient', async () => {
    fetchMock.mockResolvedValue(respond(STATUS));
    expect(await portalAccessApi.status(41)).toEqual({
      identityVerified: true,
      identityVerifiedAt: '2026-12-20T09:00:00Z',
      identityVerifiedClinic: 'Nile Family Clinic',
      access: 'SETUP_LINK_GIVEN',
      setupLinkExpiresAt: '2026-12-26T09:00:00Z',
      cardCheckedUntil: '2026-12-24T09:00:00Z',
    });
    expect(lastCall()).toEqual({ url: '/api/v1/patients/41/portal-access', method: 'GET', body: undefined });
  });

  it('sends the card number in the body, and gets the state back', async () => {
    fetchMock.mockResolvedValue(respond({ ...STATUS, access: 'NONE', setup_link_expires_at: undefined }));
    const status = await portalAccessApi.checkCard(41, '29001150100017');
    expect(status).toMatchObject({ access: 'NONE', setupLinkExpiresAt: null, cardCheckedUntil: '2026-12-24T09:00:00Z' });
    expect(lastCall()).toEqual({
      url: '/api/v1/patients/41/portal-access/card-check',
      method: 'POST',
      body: { national_id: '29001150100017' },
    });
  });

  it('gets the one-time link with nothing in the request', async () => {
    fetchMock.mockResolvedValue(respond({ setup_link: 'https://x.test/portal/setup#token=t', expires_at: '2026-12-26T09:00:00Z' }));
    expect(await portalAccessApi.giveLink(41)).toEqual({
      setupLink: 'https://x.test/portal/setup#token=t',
      expiresAt: '2026-12-26T09:00:00Z',
    });
    expect(lastCall()).toEqual({ url: '/api/v1/patients/41/portal-access/setup-link', method: 'POST', body: undefined });
  });

  it('removes access with a reason and returns the new state', async () => {
    fetchMock.mockResolvedValue(respond({ ...STATUS, access: 'NONE', setup_link_expires_at: null }));
    expect((await portalAccessApi.remove(41, 'Asked to leave')).access).toBe('NONE');
    expect(lastCall()).toEqual({
      url: '/api/v1/patients/41/portal-access/unlink',
      method: 'POST',
      body: { reason: 'Asked to leave' },
    });
  });
});
