import type { Appointment, AppointmentStatus } from '../../api/appointments';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';

export const isOpen = (status: AppointmentStatus) =>
  status === 'BOOKED' || status === 'WAITING' || status === 'WITH_DOCTOR';

export const STATUS: Record<AppointmentStatus, { label: MessageKey; tone: string }> = {
  BOOKED: { label: 'today.status.BOOKED', tone: 'muted' },
  WAITING: { label: 'today.status.WAITING', tone: 'pending' },
  WITH_DOCTOR: { label: 'today.status.WITH_DOCTOR', tone: 'ok' },
  DONE: { label: 'today.status.DONE', tone: 'muted' },
  CANCELLED: { label: 'today.status.CANCELLED', tone: 'muted' },
  NO_SHOW: { label: 'today.status.NO_SHOW', tone: 'bad' },
};

/** The patient came, and went before the visit was done. The server keeps one state for this and for a cancelled booking. */
export const hasLeft = (row: Appointment) => row.status === 'CANCELLED' && row.arrivedAt !== null;

export const statusOf = (row: Appointment): MessageKey => (hasLeft(row) ? 'today.status.LEFT' : STATUS[row.status].label);

export interface Step {
  label: MessageKey;
  to: AppointmentStatus;
}

/** The step a row's own button takes, if there is one. Somebody can only arrive on the day itself. */
export function nextStep(row: Appointment, today: string): Step | null {
  switch (row.status) {
    case 'BOOKED':
    case 'NO_SHOW':
      return row.day === today ? { label: 'today.arrived', to: 'WAITING' } : null;
    case 'WAITING':
      return { label: 'today.callIn', to: 'WITH_DOCTOR' };
    case 'WITH_DOCTOR':
      return { label: 'today.done', to: 'DONE' };
    case 'CANCELLED':
      return { label: 'today.restore', to: 'BOOKED' };
    case 'DONE':
      return row.day === today ? { label: 'today.undoDone', to: 'WITH_DOCTOR' } : null;
  }
}

/** What can happen to someone who is with the doctor, besides being done. */
export const WHILE_INSIDE: Step[] = [
  { label: 'today.back', to: 'WAITING' },
  { label: 'today.leftNow', to: 'CANCELLED' },
];

/** The other steps, behind "Change". */
export function otherSteps(row: Appointment, today: string): Step[] {
  switch (row.status) {
    case 'BOOKED':
      return [
        ...(row.day <= today ? [{ label: 'today.noShow', to: 'NO_SHOW' } as const] : []),
        { label: 'today.cancelIt', to: 'CANCELLED' },
      ];
    case 'WAITING':
      return [
        { label: 'today.notHere', to: 'BOOKED' },
        { label: 'today.left', to: 'CANCELLED' },
      ];
    case 'WITH_DOCTOR':
      return WHILE_INSIDE;
    case 'NO_SHOW':
      return [{ label: 'today.undoNoShow', to: 'BOOKED' }];
    default:
      return [];
  }
}

export const canMove = (row: Appointment) =>
  row.status === 'BOOKED' || row.status === 'WAITING' || row.status === 'NO_SHOW';

/** The desk took the file of somebody else with the same name. It is put right by arriving with the right one. */
export const canSwapFile = (row: Appointment, today: string) => row.patientId !== null && row.day === today && canMove(row);

/** The clinic's day ends at 05:00, so 00:30 comes after 23:00. Whoever has no time comes last. */
const timeKey = (row: Appointment) => (row.time === null ? '9' : (row.time < '05:00' ? '1' : '0') + row.time);

export function inOrder(rows: Appointment[], byTime: boolean): Appointment[] {
  return [...rows].sort(
    (a, b) => (byTime ? timeKey(a).localeCompare(timeKey(b)) : 0) || a.number - b.number,
  );
}

const ERRORS: Record<string, MessageKey> = {
  APPOINTMENT_CHANGED: 'today.error.CHANGED',
  APPOINTMENT_NOT_FOUND: 'today.error.CHANGED',
  APPOINTMENT_STEP_INVALID: 'today.error.CHANGED',
  APPOINTMENT_EXISTS: 'today.error.EXISTS',
  APPOINTMENT_LIST_FULL: 'today.error.FULL',
  APPOINTMENT_DAY_INVALID: 'today.error.DAY',
  APPOINTMENT_NOT_TODAY: 'today.error.NOT_TODAY',
  APPOINTMENT_DOCTOR_NOT_FOUND: 'today.error.DOCTOR',
  APPOINTMENT_NONE_WAITING: 'today.error.NONE_WAITING',
  APPOINTMENT_DOCTOR_BUSY: 'today.error.BUSY',
  APPOINTMENT_ELSEWHERE: 'today.error.ELSEWHERE',
  APPOINTMENT_DOCTOR_UNVERIFIED: 'today.error.UNVERIFIED',
  PATIENT_FILE_LINKED: 'today.error.LINKED',
  DESK_GRANT_REQUIRED: 'today.error.GRANT',
  VALIDATION_ERROR: 'form.checkFields',
};

export const refusal = (err: unknown): MessageKey => ERRORS[codeOf(err)] ?? genericErrorKey(err);
