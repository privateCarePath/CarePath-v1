// The signed-in person's own account at their clinic. Changing the password is in ./staff.ts, where
// the session it replaces lives.

import { readRoles, type HeldRole } from './clinicAdmin';
import { request } from './http';
import { staffAuth } from './staff';

export interface MyProfile {
  fullName: string;
  email: string;
  clinicName: string;
  roles: HeldRole[];
  /** Null for a password set before the server kept the date. */
  passwordChangedAt: string | null;
  /** The administrator whose link last changed the password; null when nobody's did. */
  passwordLinkBy: string | null;
}

type Raw = Record<string, unknown>;

export const myAccountApi = {
  async profile(): Promise<MyProfile> {
    const r = await request<Raw>('GET', '/me/profile', { token: staffAuth.get, refresh: staffAuth.restore });
    return {
      fullName: r.full_name as string,
      email: r.email as string,
      clinicName: r.clinic_name as string,
      roles: readRoles(r.roles as Raw[]),
      passwordChangedAt: (r.password_changed_at as string | undefined) ?? null,
      passwordLinkBy: (r.password_link_by as string | undefined) ?? null,
    };
  },
};
