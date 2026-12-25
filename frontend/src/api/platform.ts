// The platform operator's client: onboard clinics, review them, re-send the owner's link.
//
// The platform access token is held in memory only. Since disadvantage #6 a rotating refresh token
// lives in an HttpOnly cookie scoped to /api/v1/platform/auth, so a reload restores the session (at
// most 30 minutes after the last use and 8 hours after sign-in; the server enforces both).

import { ApiError, request } from './http';
import { withTabLock } from '../lib/tabLock';

export type ClinicStatus = 'PENDING' | 'VERIFIED' | 'REJECTED' | 'SUSPENDED';
export type FirstAdminStatus = 'INVITED' | 'INVITE_EXPIRED' | 'JOINED' | 'NONE';
export type ClinicType = 'CLINIC' | 'HOSPITAL';
/** The three checks the operator confirms before verifying a pending clinic. */
export type VerificationCheck = 'LICENCE' | 'PHONE' | 'ADDRESS';
export const VERIFICATION_CHECKS: VerificationCheck[] = ['LICENCE', 'PHONE', 'ADDRESS'];

export interface InviteLink {
  inviteUrl: string;
  expiresAt: string;
}

export interface ClinicSummary {
  id: number;
  name: string;
  type: ClinicType;
  address: string | null;
  phone: string | null;
  licenseNumber: string | null;
  status: ClinicStatus;
  verifiedAt: string | null;
  rejectionReason: string | null;
  createdAt: string;
  firstAdminStatus: FirstAdminStatus | null;
}

export interface ClinicDetail {
  clinic: ClinicSummary;
  firstAdmin: { fullName: string; email: string; status: FirstAdminStatus; inviteExpiresAt: string | null } | null;
  history: { action: string; at: string; reason: string | null }[];
}

export interface OnboardInput {
  type: ClinicType;
  name: string;
  address?: string;
  phone?: string;
  licenseNumber?: string;
  firstAdmin: { fullName: string; email: string; alsoDoctor: boolean; specialty?: string };
}

type Raw = Record<string, unknown>;

let token: string | null = null;
/** One refresh at a time: two callers in the same moment share it instead of replaying the cookie. */
let inflight: Promise<{ email: string } | null> | null = null;
// A refresh that fails for any reason counts as "no new token", so the caller sees the original 401.
export const platformAuth = { token: () => token, refresh: () => platformApi.refresh().then((s) => s !== null, () => false) };

function toSummary(r: Raw): ClinicSummary {
  return {
    id: r.id as number,
    name: r.name as string,
    type: r.type as ClinicType,
    address: (r.address as string | null) ?? null,
    phone: (r.phone as string | null) ?? null,
    licenseNumber: (r.license_number as string | null) ?? null,
    status: r.verification_status as ClinicStatus,
    verifiedAt: (r.verified_at as string | null) ?? null,
    rejectionReason: (r.rejection_reason as string | null) ?? null,
    createdAt: r.created_at as string,
    firstAdminStatus: (r.first_admin_status as FirstAdminStatus | null) ?? null,
  };
}

function toLink(r: Raw): InviteLink {
  return { inviteUrl: r.invite_url as string, expiresAt: r.expires_at as string };
}

function blankToUndefined(value: string | undefined) {
  const trimmed = value?.trim();
  return trimmed ? trimmed : undefined;
}

const auth = platformAuth;

export const platformApi = {
  hasSession: (): boolean => token !== null,
  /** Drops the in-memory token only; {@link logout} also ends the session on the server. */
  signOut(): void {
    token = null;
  },

  /**
   * Exchanges the refresh cookie for a new access token: the operator's email on success, null when
   * the server refuses (no cookie, expired, replayed). Other failures are rethrown.
   */
  refresh(): Promise<{ email: string } | null> {
    inflight ??= (async () => {
      try {
        const res = await withTabLock('carepath-platform-refresh', () =>
          request<{ token: string; email: string }>('POST', '/platform/auth/refresh'),
        );
        token = res.token;
        return { email: res.email };
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          token = null;
          return null;
        }
        throw err;
      } finally {
        inflight = null;
      }
    })();
    return inflight;
  },

  /** Ends the session on the server too; the in-memory token is dropped whatever happens. */
  async logout(): Promise<void> {
    token = null;
    try {
      await request('POST', '/platform/auth/logout');
    } catch {
      /* the cookie expires on its own; locally the operator is signed out either way */
    }
  },

  async login(email: string, password: string, turnstile?: string): Promise<void> {
    const res = await request<{ token: string }>('POST', '/platform/auth/login', { body: { email, password }, turnstile });
    token = res.token;
  },

  async listClinics(status?: ClinicStatus): Promise<ClinicSummary[]> {
    const query = status ? `?status=${encodeURIComponent(status)}` : '';
    const rows = await request<Raw[]>('GET', `/platform/facilities${query}`, auth);
    return rows.map(toSummary);
  },

  async clinic(id: number): Promise<ClinicDetail> {
    const r = await request<Raw>('GET', `/platform/facilities/${id}`, auth);
    const fa = r.first_admin as Raw | null;
    return {
      clinic: toSummary(r.facility as Raw),
      firstAdmin: fa
        ? {
            fullName: fa.full_name as string,
            email: fa.email as string,
            status: fa.status as FirstAdminStatus,
            inviteExpiresAt: (fa.invite_expires_at as string | null) ?? null,
          }
        : null,
      history: ((r.history as Raw[]) ?? []).map((h) => ({
        action: h.action as string,
        at: h.at as string,
        reason: (h.reason as string | null) ?? null,
      })),
    };
  },

  async onboard(input: OnboardInput): Promise<{ clinicId: number; invite: InviteLink }> {
    const fa = input.firstAdmin;
    const body = {
      type: input.type,
      name: input.name.trim(),
      address: blankToUndefined(input.address),
      phone: blankToUndefined(input.phone),
      license_number: blankToUndefined(input.licenseNumber),
      first_admin: {
        full_name: fa.fullName.trim(),
        email: fa.email.trim(),
        also_doctor: fa.alsoDoctor,
        specialty: fa.alsoDoctor ? blankToUndefined(fa.specialty) : undefined,
      },
    };
    const r = await request<Raw>('POST', '/platform/facilities', { ...auth, body });
    return { clinicId: r.facility_id as number, invite: toLink(r) };
  },

  /** Verifies a pending clinic with its checks; with none, reinstates a suspended one. */
  async verify(id: number, checks?: VerificationCheck[]): Promise<ClinicSummary> {
    const options = checks ? { ...auth, body: { checks } } : auth;
    return toSummary(await request<Raw>('POST', `/platform/facilities/${id}/verify`, options));
  },

  async reject(id: number, reason: string): Promise<ClinicSummary> {
    return toSummary(await request<Raw>('POST', `/platform/facilities/${id}/reject`, { ...auth, body: { reason } }));
  },

  async suspend(id: number, reason?: string): Promise<ClinicSummary> {
    const body = reason?.trim() ? { reason: reason.trim() } : {};
    return toSummary(await request<Raw>('POST', `/platform/facilities/${id}/suspend`, { ...auth, body }));
  },

  async reinviteFirstAdmin(id: number): Promise<InviteLink> {
    return toLink(await request<Raw>('POST', `/platform/facilities/${id}/first-admin/invite`, auth));
  },
};

/** The live clinic that already holds a licence an onboarding used, or null for any other error. */
export function licenceTakenBy(error: unknown): { id: number; name: string; status: ClinicStatus } | null {
  if (!(error instanceof ApiError) || error.status !== 409 || error.code !== 'FACILITY_LICENSE_EXISTS') return null;
  const body = (error.body && typeof error.body === 'object' ? error.body : {}) as Raw;
  const existing = body.existing as Raw | undefined;
  if (!existing || typeof existing.id !== 'number') return null;
  return { id: existing.id, name: String(existing.name ?? ''), status: existing.status as ClinicStatus };
}
