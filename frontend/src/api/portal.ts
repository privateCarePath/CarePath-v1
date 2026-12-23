// The patient's client: setup from a doctor's link, sign-in, and the portal home.
//
// The access token is held in memory only. The rotating refresh token lives in an HttpOnly cookie
// scoped to /api/v1/portal/auth, so a reload restores the session (at most 14 days after the last
// use and 30 days after sign-in; the server enforces both).

import { ApiError, request } from './http';
import { withTabLock } from '../lib/tabLock';

export interface LinkedClinic {
  id: number;
  name: string;
}

export interface PortalProfile {
  /** From the newest linked clinic; null when none is linked. */
  fullName: string | null;
  email: string;
  identityVerified: boolean;
  identityVerifiedAt: string | null;
  identityVerifiedClinic: string | null;
  clinics: LinkedClinic[];
}

/** A correction, shown under the visit it corrects. */
export interface PortalCorrection {
  id: number;
  doctorName: string;
  doctorSpecialty: string | null;
  diagnosis: string | null;
  hasNotes: boolean;
  /** Only on the visit's own page; the list says {@link hasNotes}. */
  notes: string | null;
  reason: string;
  createdAt: string;
}

export interface PortalVisit {
  id: number;
  clinic: string;
  doctorName: string;
  doctorSpecialty: string | null;
  departmentName: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  hasNotes: boolean;
  /** Only on the visit's own page; the list says {@link hasNotes}. */
  notes: string | null;
  /** Set when this corrects a visit that was voided, so it stands on its own. */
  correctionReason: string | null;
  createdAt: string;
  corrections: PortalCorrection[];
}

type Raw = Record<string, unknown>;

const text = (value: unknown): string | null => (value as string | null | undefined) ?? null;

function toCorrection(r: Raw): PortalCorrection {
  return {
    id: r.id as number,
    doctorName: r.doctor_name as string,
    doctorSpecialty: text(r.doctor_specialty),
    diagnosis: text(r.diagnosis),
    hasNotes: r.has_notes === true,
    notes: text(r.notes),
    reason: r.reason as string,
    createdAt: r.created_at as string,
  };
}

function toVisit(r: Raw): PortalVisit {
  return {
    id: r.id as number,
    clinic: r.clinic as string,
    doctorName: r.doctor_name as string,
    doctorSpecialty: text(r.doctor_specialty),
    departmentName: text(r.department_name),
    visitDatetime: r.visit_datetime as string,
    diagnosis: text(r.diagnosis),
    hasNotes: r.has_notes === true,
    notes: text(r.notes),
    correctionReason: text(r.correction_reason),
    createdAt: r.created_at as string,
    corrections: ((r.corrections as Raw[] | undefined) ?? []).map(toCorrection),
  };
}

interface Issued {
  token: string;
}

let token: string | null = null;
/** One refresh at a time: two callers in the same moment share it instead of replaying the cookie. */
let inflight: Promise<boolean> | null = null;
// A refresh that fails for any reason counts as "no new token", so the caller sees the original 401.
const auth = { token: () => token, refresh: () => portalApi.refresh().catch(() => false) };

export const portalApi = {
  hasSession: (): boolean => token !== null,
  /** Drops the in-memory token only; {@link logout} also ends the session on the server. */
  signOut(): void {
    token = null;
  },

  /** Exchanges the refresh cookie for a new token; false when the server refuses. Other failures are rethrown. */
  refresh(): Promise<boolean> {
    inflight ??= (async () => {
      try {
        token = (await withTabLock('carepath-portal-refresh', () => request<Issued>('POST', '/portal/auth/refresh'))).token;
        return true;
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          token = null;
          return false;
        }
        throw err;
      } finally {
        inflight = null;
      }
    })();
    return inflight;
  },

  async setup(linkToken: string, email: string, password: string, turnstile?: string): Promise<void> {
    const body = { token: linkToken, email, password };
    token = (await request<Issued>('POST', '/portal/auth/setup', { body, turnstile })).token;
  },

  /** Signs in to the account the patient already has, from a doctor's link, and adds that clinic. */
  async addClinic(linkToken: string, email: string, password: string, turnstile?: string): Promise<void> {
    const body = { token: linkToken, email, password };
    token = (await request<Issued>('POST', '/portal/auth/link', { body, turnstile })).token;
  },

  async login(email: string, password: string, turnstile?: string): Promise<void> {
    token = (await request<Issued>('POST', '/portal/auth/login', { body: { email, password }, turnstile })).token;
  },

  /**
   * Drops the in-memory token, then ends the session on the server. Rejects when the server was not
   * reached: the cookie is then still good, and the caller must not call the patient signed out.
   */
  async logout(): Promise<void> {
    token = null;
    await request('POST', '/portal/auth/logout');
  },

  async me(): Promise<PortalProfile> {
    const r = await request<Record<string, unknown>>('GET', '/portal/me', auth);
    return {
      fullName: (r.full_name as string | null) ?? null,
      email: r.email as string,
      identityVerified: r.identity_verified === true,
      identityVerifiedAt: (r.identity_verified_at as string | null) ?? null,
      identityVerifiedClinic: (r.identity_verified_clinic as string | null) ?? null,
      clinics: (r.clinics as LinkedClinic[] | undefined) ?? [],
    };
  },

  /** Every visit the patient may read, newest first, without notes. */
  async visits(): Promise<PortalVisit[]> {
    return (await request<Raw[]>('GET', '/portal/visits', auth)).map(toVisit);
  },

  /** One visit with its notes; a 404 for any visit the patient may not read. */
  async visit(id: number): Promise<PortalVisit> {
    return toVisit(await request<Raw>('GET', `/portal/visits/${id}`, auth));
  },
};
