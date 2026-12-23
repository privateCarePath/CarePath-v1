import type { Amendment, Visit } from '../../api/visits';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';

export const DIAGNOSIS_MAX = 2000;
export const NOTES_MAX = 10000;
export const REASON_MAX = 1000;

const CODES = ['VISIT_EMPTY', 'VISIT_IN_FUTURE', 'SELF_VISIT', 'VISIT_VOIDED', 'OWN_REPORT'] as const;

/** The line for a refused visit save or reply: the code's own message where it has one, else the generic line. */
export function visitErrorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  return (CODES as readonly string[]).includes(code) ? (`patients.visits.error.${code}` as MessageKey) : genericErrorKey(err);
}

/**
 * What stands of a visit: the version to correct (`target`) and the newest wording that isn't voided
 * (`text`). The visit itself is the target unless it is voided: then its newest standing correction
 * is both. Null when every version is voided.
 */
export function standing(visit: Visit): { target: number; text: Visit | Amendment } | null {
  const newest = visit.amendments.filter((a) => !a.voided).at(-1);
  if (!visit.voided) return { target: visit.id, text: newest ?? visit };
  return newest ? { target: newest.id, text: newest } : null;
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Now as a `datetime-local` value (YYYY-MM-DDTHH:mm) in the browser's own time zone. */
export function localNow(now = new Date()): string {
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}T${pad(now.getHours())}:${pad(now.getMinutes())}`;
}

/**
 * A `datetime-local` value with the browser's offset for that moment, e.g. 2026-12-19T23:30:00+02:00,
 * so the server stores the time the doctor saw, on the day the doctor saw it.
 */
export function withOffset(local: string): string {
  const minute = local.slice(0, 16);
  const offset = -new Date(minute).getTimezoneOffset();
  const sign = offset >= 0 ? '+' : '-';
  const abs = Math.abs(offset);
  return `${minute}:00${sign}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`;
}
