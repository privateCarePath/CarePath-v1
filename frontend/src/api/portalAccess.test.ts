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
    });
    expect(lastCall()).toEqual({ url: '/api/v1/patients/41/portal-access', method: 'GET', body: undefined });
  });

  it('sends the card number in the body, and the answer only when there is one', async () => {
    fetchMock.mockImplementation(async () =>
      respond({ outcome: 'CONFIRM_ACCOUNT', setup_link: null, expires_at: null, masked_email: 'm•••@gmail.com' }),
    );
    expect(await portalAccessApi.give(41, '29001150100017')).toEqual({
      outcome: 'CONFIRM_ACCOUNT',
      setupLink: null,
      expiresAt: null,
      maskedEmail: 'm•••@gmail.com',
    });
    expect(lastCall()).toEqual({
      url: '/api/v1/patients/41/portal-access',
      method: 'POST',
      body: { national_id: '29001150100017' },
    });

    await portalAccessApi.give(41, '29001150100017', 'LINK_EXISTING');
    expect(lastCall().body).toEqual({ national_id: '29001150100017', account_choice: 'LINK_EXISTING' });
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
