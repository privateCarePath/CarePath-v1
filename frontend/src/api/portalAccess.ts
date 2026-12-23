// Portal access, from the patient file: the desk checks the ID card, then a doctor gives the patient
// a one-time link. Only the patient adds the clinic, by signing in or setting up from it. The card
// number travels only in a body.

import { request } from './http';
import { staffAuth } from './staff';

/** NONE, a link given and not used (also once it has expired), or linked to this clinic. */
export type PortalAccess = 'NONE' | 'SETUP_LINK_GIVEN' | 'LINKED';

export interface PortalAccessStatus {
  identityVerified: boolean;
  identityVerifiedAt: string | null;
  identityVerifiedClinic: string | null;
  access: PortalAccess;
  setupLinkExpiresAt: string | null;
  /** Until when a doctor here may give a link after the last card check; null when it isn't good. */
  cardCheckedUntil: string | null;
}

export interface GivenAccess {
  /** Shown once and never readable again. */
  setupLink: string;
  expiresAt: string;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };
const path = (patientId: number) => `/patients/${encodeURIComponent(patientId)}/portal-access`;
const text = (v: unknown): string | null => (typeof v === 'string' ? v : null);

function toStatus(r: Raw): PortalAccessStatus {
  return {
    identityVerified: r.identity_verified === true,
    identityVerifiedAt: text(r.identity_verified_at),
    identityVerifiedClinic: text(r.identity_verified_clinic),
    access: r.access as PortalAccess,
    setupLinkExpiresAt: text(r.setup_link_expires_at),
    cardCheckedUntil: text(r.card_checked_until),
  };
}

export const portalAccessApi = {
  async status(patientId: number): Promise<PortalAccessStatus> {
    return toStatus(await request<Raw>('GET', path(patientId), auth));
  },

  async checkCard(patientId: number, nationalId: string): Promise<PortalAccessStatus> {
    return toStatus(await request<Raw>('POST', `${path(patientId)}/card-check`, { ...auth, body: { national_id: nationalId } }));
  },

  async giveLink(patientId: number): Promise<GivenAccess> {
    const r = await request<Raw>('POST', `${path(patientId)}/setup-link`, auth);
    return { setupLink: r.setup_link as string, expiresAt: r.expires_at as string };
  },

  async remove(patientId: number, reason: string): Promise<PortalAccessStatus> {
    return toStatus(await request<Raw>('POST', `${path(patientId)}/unlink`, { ...auth, body: { reason } }));
  },
};
