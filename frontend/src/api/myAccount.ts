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
  /** Null when the server can't send email, so there is nothing to confirm it with. */
  emailConfirmed: boolean | null;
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
      emailConfirmed: (r.email_confirmed as boolean | undefined) ?? null,
    };
  },

  /** Sends a code to the caller's own email. */
  async sendEmailCode(): Promise<void> {
    await request('POST', '/me/email-code', { token: staffAuth.get, refresh: staffAuth.restore });
  },

  async confirmEmail(code: string): Promise<void> {
    await request('POST', '/me/email-code/confirm', { body: { code }, token: staffAuth.get, refresh: staffAuth.restore });
  },
};
