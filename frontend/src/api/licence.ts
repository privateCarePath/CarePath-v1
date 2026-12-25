// A doctor's own syndicate licence: the number they send, and where CarePath's check of it stands.

import { request } from './http';
import { staffAuth } from './staff';

export type LicenceStatus = 'NOT_SENT' | 'PENDING' | 'VERIFIED' | 'REJECTED' | 'WITHDRAWN';

export const SYNDICATES = ['DOCTORS', 'DENTISTS', 'PHYSIOTHERAPISTS'] as const;
export type Syndicate = (typeof SYNDICATES)[number];

export interface MyLicence {
  status: LicenceStatus;
  /** Null, like the number, until something is sent. */
  syndicate: Syndicate | null;
  number: string | null;
  sentAt: string | null;
  decidedAt: string | null;
  /** Why it was rejected or withdrawn. */
  reason: string | null;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

function read(r: Raw): MyLicence {
  return {
    status: r.status as LicenceStatus,
    syndicate: (r.syndicate as Syndicate | undefined) ?? null,
    number: (r.number as string | undefined) ?? null,
    sentAt: (r.sent_at as string | undefined) ?? null,
    decidedAt: (r.decided_at as string | undefined) ?? null,
    reason: (r.reason as string | undefined) ?? null,
  };
}

export const licenceApi = {
  async mine(): Promise<MyLicence> {
    return read(await request<Raw>('GET', '/me/licence', auth));
  },

  /** Sends a number, or another one while the first still waits. */
  async send(syndicate: Syndicate, number: string): Promise<MyLicence> {
    return read(await request<Raw>('PUT', '/me/licence', { ...auth, body: { syndicate, number } }));
  },
};
