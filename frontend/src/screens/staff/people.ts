import type { PendingInvite, RosterEntry } from '../../api/clinicAdmin';
import type { StaffType } from '../../lib/jwt';

const ORDER: StaffType[] = ['ADMIN', 'DOCTOR', 'NURSE', 'RECEPTIONIST'];

export interface StaffPerson {
  key: string;
  userId: number | null;
  personId: number;
  fullName: string;
  roles: StaffType[];
  specialty: string | null;
  joinedAt: string;
  grants: RosterEntry[];
}

export interface InvitedPerson {
  key: string;
  userId: number | null;
  fullName: string;
  email: string | null;
  roles: StaffType[];
  specialty: string | null;
  invitedAt: string;
  inviteExpiresAt: string | null;
  grants: PendingInvite[];
}

export function sortRoles(roles: StaffType[]): StaffType[] {
  return ORDER.filter((r) => roles.includes(r));
}

/** One row per person: the grants (one per role) of the same login, or failing that the same person. */
export function groupRoster(entries: RosterEntry[]): StaffPerson[] {
  const people = new Map<string, StaffPerson>();
  for (const e of entries) {
    const key = e.userId !== null ? `u${e.userId}` : `p${e.personId}`;
    const p = people.get(key);
    if (p) {
      p.grants.push(e);
      p.roles = sortRoles([...p.roles, e.staffType]);
      p.specialty ??= e.specialty;
      if (e.joinedAt < p.joinedAt) p.joinedAt = e.joinedAt;
    } else {
      people.set(key, {
        key,
        userId: e.userId,
        personId: e.personId,
        fullName: e.fullName ?? '—',
        roles: [e.staffType],
        specialty: e.specialty,
        joinedAt: e.joinedAt,
        grants: [e],
      });
    }
  }
  return [...people.values()];
}

export function groupInvites(entries: PendingInvite[]): InvitedPerson[] {
  const people = new Map<string, InvitedPerson>();
  for (const e of entries) {
    const key = e.userId !== null ? `u${e.userId}` : `p${e.personId}`;
    const p = people.get(key);
    if (p) {
      p.grants.push(e);
      p.roles = sortRoles([...p.roles, e.staffType]);
      p.specialty ??= e.specialty;
    } else {
      people.set(key, {
        key,
        userId: e.userId,
        fullName: e.fullName ?? '—',
        email: e.email,
        roles: [e.staffType],
        specialty: e.specialty,
        invitedAt: e.invitedAt,
        inviteExpiresAt: e.inviteExpiresAt,
        grants: [e],
      });
    }
  }
  return [...people.values()];
}
