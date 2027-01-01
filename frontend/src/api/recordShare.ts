// A patient shares their record with one doctor (D32), the doctor's side: ask with a code, know whether
// the patient agreed, and read. Every address is a 404 while sharing is off.

import type { AllergyState } from './allergies';
import { request } from './http';
import type { PortalAnswer } from './portal';
import { staffAuth } from './staff';
import type { DisputeReason } from './visits';

export interface ShareStatus {
  /** About this doctor and this file only. A refusal and a wrong person are WAITING until the time is over. */
  state: 'NONE' | 'WAITING' | 'OPEN';
  until: string | null;
  /** With OPEN: a newer code still waits for the patient. */
  newCodeWaiting: boolean;
  trial: boolean;
}

export interface SharedReport {
  reason: DisputeReason | null;
  detail: string | null;
  answers: PortalAnswer[];
}

export interface SharedCorrection {
  doctorName: string | null;
  doctorSpecialty: string | null;
  diagnosis: string | null;
  notes: string | null;
  reason: string | null;
  createdAt: string;
  report: SharedReport | null;
}

export interface SharedVisit {
  doctorName: string | null;
  doctorSpecialty: string | null;
  departmentName: string | null;
  visitDatetime: string;
  diagnosis: string | null;
  notes: string | null;
  /** Set when this corrects a version that isn't shown. */
  correctionReason: string | null;
  corrections: SharedCorrection[];
  report: SharedReport | null;
}

export interface SharedClinic {
  clinic: string;
  /** `state` says what the list means: an empty one is not "none". */
  allergies: {
    state: AllergyState;
    lines: { substance: string; reaction: string | null; recordedAt: string }[];
    noneKnownAt: string | null;
  };
  visits: SharedVisit[];
}

export interface SharedRecord {
  until: string;
  clinics: SharedClinic[];
}

type Raw = Record<string, unknown>;

const auth = { token: staffAuth.get, refresh: staffAuth.restore };
const path = (patientId: number) => `/patients/${encodeURIComponent(patientId)}/record-share`;
const text = (value: unknown): string | null => (typeof value === 'string' ? value : null);
const list = (value: unknown): Raw[] => (value as Raw[] | undefined) ?? [];

function toReport(value: unknown): SharedReport | null {
  if (!value) return null;
  const r = value as Raw;
  return {
    reason: text(r.reason) as DisputeReason | null,
    detail: text(r.detail),
    answers: list(r.answers).map((a) => ({
      kind: a.kind as PortalAnswer['kind'],
      body: a.body as string,
      createdAt: a.created_at as string,
    })),
  };
}

const toCorrection = (r: Raw): SharedCorrection => ({
  doctorName: text(r.doctor_name),
  doctorSpecialty: text(r.doctor_specialty),
  diagnosis: text(r.diagnosis),
  notes: text(r.notes),
  reason: text(r.reason),
  createdAt: r.created_at as string,
  report: toReport(r.report),
});

const toVisit = (r: Raw): SharedVisit => ({
  doctorName: text(r.doctor_name),
  doctorSpecialty: text(r.doctor_specialty),
  departmentName: text(r.department_name),
  visitDatetime: r.visit_datetime as string,
  diagnosis: text(r.diagnosis),
  notes: text(r.notes),
  correctionReason: text(r.correction_reason),
  corrections: list(r.corrections).map(toCorrection),
  report: toReport(r.report),
});

function toClinic(r: Raw): SharedClinic {
  const allergies = r.allergies as Raw;
  return {
    clinic: r.clinic as string,
    allergies: {
      state: allergies.state as AllergyState,
      lines: list(allergies.lines).map((line) => ({
        substance: line.substance as string,
        reaction: text(line.reaction),
        recordedAt: line.recorded_at as string,
      })),
      noneKnownAt: text(allergies.none_known_at),
    },
    visits: list(r.visits).map(toVisit),
  };
}

export const recordShareApi = {
  /** A new code, which ends this doctor's earlier one for the file. The link is for the QR only. */
  async ask(patientId: number): Promise<{ shareLink: string }> {
    const r = await request<Raw>('POST', `${path(patientId)}/requests`, auth);
    return { shareLink: r.share_link as string };
  },

  /** No medical data, and no line in the log, so it can be asked again and again. */
  async status(patientId: number): Promise<ShareStatus> {
    const r = await request<Raw>('GET', path(patientId), auth);
    return { state: r.state as ShareStatus['state'], until: text(r.until), newCodeWaiting: r.new_code_waiting === true, trial: r.trial === true };
  },

  /** Each read is a line that the patient sees. */
  async record(patientId: number): Promise<SharedRecord> {
    const r = await request<Raw>('GET', `${path(patientId)}/record`, auth);
    return { until: r.until as string, clinics: list(r.clinics).map(toClinic) };
  },
};
