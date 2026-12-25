import type { Amendment, DisputeReason, Visit } from '../../api/visits';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';

export const DIAGNOSIS_MAX = 2000;
export const NOTES_MAX = 10000;
export const REASON_MAX = 1000;

const CODES = ['VISIT_EMPTY', 'VISIT_IN_FUTURE', 'SELF_VISIT', 'VISIT_VOIDED', 'OWN_REPORT'] as const;

/** The line for a refused visit save or reply: the code's own message where it has one, else the generic line. */
export function visitErrorKey(err: unknown): MessageKey {
  const code = codeOf(err);
  if (code === 'PATIENT_FILE_LINKED') return 'patients.link.changed';
  if (code === 'DOCTOR_NOT_VERIFIED') return 'patients.visits.error.DOCTOR_NOT_VERIFIED';
  return (CODES as readonly string[]).includes(code) ? (`patients.visits.error.${code}` as MessageKey) : genericErrorKey(err);
}

/** A version a patient reported, as the dialogs about it need it. */
export interface ReportedVersion {
  /** The version's own id, not the visit's. */
  visitId: number;
  visitDatetime: string;
  /** Set when the version is a correction: when it was written. */
  correctedAt: string | null;
  voided: boolean;
  reason: DisputeReason | null;
  detail: string | null;
}

export function reportedVersion(v: Visit | Amendment): ReportedVersion {
  return {
    visitId: v.id,
    visitDatetime: v.visitDatetime,
    correctedAt: v.amendmentReason !== null ? v.createdAt : null,
    voided: v.voided !== null,
    reason: v.review?.reason ?? null,
    detail: v.review?.detail ?? null,
  };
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

/**
 * The wording a paper for the patient has: what stands. Null when nothing stands, and for a visit
 * hidden from the patient: the paper would hand them what the doctor hid.
 */
export function printable(visit: Visit): Visit | Amendment | null {
  return visit.patientVisible ? (standing(visit)?.text ?? null) : null;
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
