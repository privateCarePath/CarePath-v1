// Portal access, from the patient file: the desk checks the ID card, then links the patient's
// account to this clinic or gives a one-time setup link. The card number travels only in a body.

import { request } from './http';
import { staffAuth } from './staff';

/** NONE, a link given and not used (also once it has expired), or linked to this clinic. */
export type PortalAccess = 'NONE' | 'SETUP_LINK_GIVEN' | 'LINKED';
/** The patient's answer about an account they already have. */
export type AccountChoice = 'LINK_EXISTING' | 'NEW_SETUP_LINK';

export interface PortalAccessStatus {
  identityVerified: boolean;
  identityVerifiedAt: string | null;
  identityVerifiedClinic: string | null;
  access: PortalAccess;
  setupLinkExpiresAt: string | null;
}

export interface GivenAccess {
  outcome: 'SETUP_LINK' | 'LINKED' | 'CONFIRM_ACCOUNT';
  /** Shown once and never readable again. */
  setupLink: string | null;
  expiresAt: string | null;
  maskedEmail: string | null;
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
  };
}

export const portalAccessApi = {
  async status(patientId: number): Promise<PortalAccessStatus> {
    return toStatus(await request<Raw>('GET', path(patientId), auth));
  },

  async give(patientId: number, nationalId: string, accountChoice?: AccountChoice): Promise<GivenAccess> {
    const body = { national_id: nationalId, ...(accountChoice ? { account_choice: accountChoice } : {}) };
    const r = await request<Raw>('POST', path(patientId), { ...auth, body });
    return {
      outcome: r.outcome as GivenAccess['outcome'],
      setupLink: text(r.setup_link),
      expiresAt: text(r.expires_at),
      maskedEmail: text(r.masked_email),
    };
  },

  async remove(patientId: number, reason: string): Promise<PortalAccessStatus> {
    return toStatus(await request<Raw>('POST', `${path(patientId)}/unlink`, { ...auth, body: { reason } }));
  },
};
