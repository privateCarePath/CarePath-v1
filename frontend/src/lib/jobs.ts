import type { Locale } from '../i18n/I18n';
import type { MessageKey } from '../i18n/messages';

// A page left open while the server was updated can meet a job that isn't here: it is left out
// rather than shown as a raw code.
const JOBS: Partial<Record<string, MessageKey>> = {
  ADMIN: 'role.ADMIN',
  DOCTOR: 'role.DOCTOR',
  NURSE: 'role.NURSE',
  RECEPTIONIST: 'role.RECEPTIONIST',
};

/** The jobs in words, as one list; empty when none is known. */
export function jobNames(roles: string[], t: (key: MessageKey) => string, locale: Locale): string {
  return roles
    .flatMap((role) => JOBS[role] ?? [])
    .map((key) => t(key))
    .join(locale === 'ar' ? '، ' : ', ');
}
