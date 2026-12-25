// A clinic admin's calls: the staff roster, invites not yet accepted, invite, re-send, cancel and
// remove. They ride on the staff session (./staff.ts): its in-memory token, and its refresh
// cookie when the token runs out mid-task.

import type { StaffType } from '../lib/jwt';
import type { LicenceStatus } from './licence';
import { request } from './http';
import type { InviteLink } from './platform';
import { staffAuth } from './staff';

export interface RosterEntry {
  staffRoleId: number;
  userId: number | null;
  personId: number;
  fullName: string | null;
  staffType: StaffType;
  specialty: string | null;
  joinedAt: string;
}

export interface PendingInvite {
  staffRoleId: number;
  userId: number | null;
  personId: number;
  staffType: StaffType;
  fullName: string | null;
  email: string | null;
  specialty: string | null;
  invitedAt: string;
  inviteExpiresAt: string | null;
}

export interface StaffProfile {
  id: number;
  fullName: string;
  email: string;
}

/** One staff member as their page shows them: numbers about their work, never about a patient. */
export interface StaffMember {
  personId: number;
  fullName: string;
  email: string;
  /** The caller's own page. */
  self: boolean;
  roles: HeldRole[];
  visitsRecorded: number;
  lastVisitAt: string | null;
  /** A doctor's licence check; null for anyone else. */
  licenceStatus: LicenceStatus | null;
}

/** A role held now, and since when. */
export interface HeldRole {
  staffType: StaffType;
  specialty: string | null;
  joinedAt: string;
}

/** Someone who used to work at the clinic, with the roles they had. */
export interface FormerPerson {
  personId: number;
  fullName: string;
  email: string;
  roles: StaffType[];
}

export type ClinicVerificationStatus = 'PENDING' | 'VERIFIED' | 'REJECTED' | 'SUSPENDED';

/** Where the signed-in clinic is in the platform's review, and since when it exists. */
export interface ClinicStatus {
  status: ClinicVerificationStatus;
  since: string;
}

export interface InviteInput {
  fullName: string;
  email: string;
  staffTypes: StaffType[];
  specialty?: string;
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };

function toLink(r: Raw): InviteLink {
  return { inviteUrl: r.invite_url as string, expiresAt: r.expires_at as string };
}

/** The roles to give, with a specialty only for a doctor. */
function toRoles(staffTypes: StaffType[], specialty?: string) {
  const named = staffTypes.includes('DOCTOR') ? specialty?.trim() : undefined;
  return { staff_types: staffTypes, ...(named ? { specialty: named } : {}) };
}

export function readRoles(roles: Raw[]): HeldRole[] {
  return roles.map((r) => ({
    staffType: r.staff_type as StaffType,
    specialty: (r.specialty as string | undefined) ?? null,
    joinedAt: r.joined_at as string,
  }));
}

export const clinicAdminApi = {
  /** Any staff member's own clinic status: PENDING opens Team only, until the platform verifies it. */
  async status(): Promise<ClinicStatus> {
    const r = await request<Raw>('GET', '/clinic/status', auth);
    return { status: r.verification_status as ClinicVerificationStatus, since: r.created_at as string };
  },

  async roster(): Promise<RosterEntry[]> {
    const rows = await request<Raw[]>('GET', '/clinic/staff', auth);
    return rows.map((r) => ({
      staffRoleId: r.staff_role_id as number,
      userId: (r.user_id as number | null) ?? null,
      personId: r.person_id as number,
      fullName: (r.full_name as string | null) ?? null,
      staffType: r.staff_type as StaffType,
      specialty: (r.specialty as string | null) ?? null,
      joinedAt: r.joined_at as string,
    }));
  },

  async pending(): Promise<PendingInvite[]> {
    const rows = await request<Raw[]>('GET', '/clinic/staff/pending', auth);
    return rows.map((r) => ({
      staffRoleId: r.staff_role_id as number,
      userId: (r.user_id as number | null) ?? null,
      personId: r.person_id as number,
      staffType: r.staff_type as StaffType,
      fullName: (r.full_name as string | null) ?? null,
      email: (r.email as string | null) ?? null,
      specialty: (r.specialty as string | null) ?? null,
      invitedAt: r.invited_at as string,
      inviteExpiresAt: (r.invite_expires_at as string | null) ?? null,
    }));
  },

  async invite(input: InviteInput): Promise<{ userId: number; invite: InviteLink }> {
    const body = {
      full_name: input.fullName.trim(),
      email: input.email.trim(),
      ...toRoles(input.staffTypes, input.specialty),
    };
    const r = await request<Raw>('POST', '/users/invite', { ...auth, body });
    return { userId: r.user_id as number, invite: toLink(r) };
  },

  async reinvite(userId: number): Promise<InviteLink> {
    return toLink(await request<Raw>('POST', `/users/${userId}/invite`, auth));
  },

  async cancel(staffRoleId: number): Promise<void> {
    await request<void>('POST', `/clinic/staff/${staffRoleId}/cancel`, auth);
  },

  /** The signed-in admin's own name, which a reload does not keep (only the token survives). */
  async me(userId: number): Promise<StaffProfile> {
    const r = await request<Raw>('GET', `/users/${userId}`, auth);
    return { id: r.id as number, fullName: r.full_name as string, email: r.email as string };
  },

  async person(personId: number): Promise<StaffMember> {
    const r = await request<Raw>('GET', `/clinic/staff/people/${personId}`, auth);
    return {
      personId: r.person_id as number,
      fullName: r.full_name as string,
      email: r.email as string,
      self: r.self as boolean,
      roles: readRoles(r.roles as Raw[]),
      visitsRecorded: r.visits_recorded as number,
      lastVisitAt: (r.last_visit_at as string | undefined) ?? null,
      licenceStatus: (r.licence_status as LicenceStatus | undefined) ?? null,
    };
  },

  /** A one-time link for someone who forgot their password; it cancels the one before. */
  async passwordLink(personId: number): Promise<InviteLink> {
    return toLink(await request<Raw>('POST', `/clinic/staff/people/${personId}/password-link`, auth));
  },

  async former(): Promise<FormerPerson[]> {
    const rows = await request<Raw[]>('GET', '/clinic/staff/former', auth);
    return rows.map((r) => ({
      personId: r.person_id as number,
      fullName: r.full_name as string,
      email: r.email as string,
      roles: r.roles as StaffType[],
    }));
  },

  /** Invites someone who used to work here, with the login they had. */
  async inviteAgain(personId: number, input: { staffTypes: StaffType[]; specialty?: string }): Promise<InviteLink> {
    const body = toRoles(input.staffTypes, input.specialty);
    return toLink(await request<Raw>('POST', `/clinic/staff/people/${personId}/invite`, { ...auth, body }));
  },

  /** Removes a person from the clinic in one step: every role and their open invite, or nothing. */
  async removePerson(personId: number, reason: string): Promise<void> {
    await request<void>('POST', `/clinic/staff/people/${personId}/remove`, { ...auth, body: { reason: reason.trim() } });
  },

  async revoke(staffRoleId: number, reason: string): Promise<void> {
    await request<void>('POST', `/clinic/staff/${staffRoleId}/revoke`, { ...auth, body: { reason: reason.trim() } });
  },
};
